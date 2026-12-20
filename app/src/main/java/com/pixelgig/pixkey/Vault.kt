package com.pixelgig.pixkey

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Entity(tableName = "credentials")
data class Credential(
    @PrimaryKey val id: String,
    val provider: String,
    val label: String,
    val apiKey: String,
    val tags: String,
    val notes: String,
    val agents: String,
    val expiry: String,
    @ColumnInfo(defaultValue = "'{}'") val details: String = "{}",
    @ColumnInfo(defaultValue = "''") val email: String = "",
    @ColumnInfo(defaultValue = "'openai'") val apiFormat: String = "openai",
    @ColumnInfo(defaultValue = "''") val dashboardUrl: String = "",
    @ColumnInfo(defaultValue = "''") val plan: String = "",
    @ColumnInfo(defaultValue = "''") val modelIds: String = "",
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    @ColumnInfo(defaultValue = "1") val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "''") val linkedProviderId: String = "",
    @ColumnInfo(defaultValue = "''") val poolId: String = "",
)

fun Credential.toRecord(): CredentialRecord = CredentialRecord(
    id = id, provider = provider, label = label, apiKey = apiKey, tags = tags, notes = notes,
    agents = agents, expiry = expiry, details = details, email = email, apiFormat = apiFormat,
    dashboardUrl = dashboardUrl, plan = plan, modelIds = modelIds, favorite = favorite,
    enabled = enabled, pinned = pinned, createdAt = createdAt, updatedAt = updatedAt,
    linkedProviderId = linkedProviderId, poolId = poolId,
)

fun CredentialRecord.toEntity(): Credential = Credential(
    id = id, provider = provider, label = label, apiKey = apiKey, tags = tags, notes = notes,
    agents = agents, expiry = expiry, details = details, email = email, apiFormat = apiFormat,
    dashboardUrl = dashboardUrl, plan = plan, modelIds = modelIds, favorite = favorite,
    enabled = enabled, pinned = pinned, createdAt = createdAt, updatedAt = updatedAt,
    linkedProviderId = linkedProviderId, poolId = poolId,
)

@Entity(
    tableName = "usage_events",
    indices = [Index(value = ["externalKey"], unique = true)],
)
data class UsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val externalKey: String,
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

fun UsageEntity.toEvent(): UsageEvent = UsageEvent(
    key = externalKey, credentialId = credentialId, provider = provider, model = model,
    timestamp = timestamp, promptTokens = promptTokens, completionTokens = completionTokens,
    cachedTokens = cachedTokens, source = source, ttftMs = ttftMs, totalMs = totalMs,
)

@Dao
interface CredentialDao {
    @Query("SELECT * FROM credentials ORDER BY favorite DESC, pinned DESC, provider, label")
    suspend fun all(): List<Credential>

    @Query("SELECT * FROM credentials WHERE id = :id")
    suspend fun get(id: String): Credential?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: Credential)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBackup(items: List<Credential>)

    @Delete
    suspend fun remove(item: Credential)

    @Query("DELETE FROM credentials")
    suspend fun clear()
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM usage_events ORDER BY timestamp DESC LIMIT 5000")
    suspend fun all(): List<UsageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<UsageEntity>)

    @Query("DELETE FROM usage_events")
    suspend fun clear()
}

@Database(entities = [Credential::class, UsageEntity::class], version = 3, exportSchema = false)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun credentials(): CredentialDao
    abstract fun usage(): UsageDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE credentials ADD COLUMN details TEXT NOT NULL DEFAULT '{}'")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val columns = listOf(
            "email TEXT NOT NULL DEFAULT ''",
            "apiFormat TEXT NOT NULL DEFAULT 'openai'",
            "dashboardUrl TEXT NOT NULL DEFAULT ''",
            "plan TEXT NOT NULL DEFAULT ''",
            "modelIds TEXT NOT NULL DEFAULT ''",
            "favorite INTEGER NOT NULL DEFAULT 0",
            "enabled INTEGER NOT NULL DEFAULT 1",
            "pinned INTEGER NOT NULL DEFAULT 0",
            "createdAt INTEGER NOT NULL DEFAULT 0",
            "updatedAt INTEGER NOT NULL DEFAULT 0",
            "linkedProviderId TEXT NOT NULL DEFAULT ''",
            "poolId TEXT NOT NULL DEFAULT ''",
        )
        for (col in columns) {
            val name = col.substringBefore(' ')
            val exists = db.query("PRAGMA table_info(credentials)").use { cursor ->
                var found = false
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0 && cursor.getString(nameIndex) == name) found = true
                }
                found
            }
            if (!exists) db.execSQL("ALTER TABLE credentials ADD COLUMN $col")
        }
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS usage_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "externalKey TEXT NOT NULL, credentialId TEXT NOT NULL, provider TEXT NOT NULL, " +
                "model TEXT NOT NULL, timestamp INTEGER NOT NULL, promptTokens INTEGER NOT NULL, " +
                "completionTokens INTEGER NOT NULL, cachedTokens INTEGER NOT NULL, " +
                "source TEXT NOT NULL, ttftMs INTEGER, totalMs INTEGER)"
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_usage_events_externalKey ON usage_events(externalKey)")
    }
}

class VaultKeyLostException(message: String) : Exception(message)

/**
 * Opens the SQLCipher vault. The random database passphrase is wrapped by a non-exportable
 * Android Keystore AES key. Two wrapper slots exist ("locked" while app lock is enabled and
 * "open" while disabled) so rewrapping is safe if interrupted. The 0.3.1 wrapper slot is read
 * once and upgraded.
 */
class Vault(private val context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("vault_wrapper", Context.MODE_PRIVATE)
    private val lockedAlias = "pixkey.vault.locked.v1"
    private val openAlias = "pixkey.vault.open.v1"
    private val legacyAlias = "pixkey.vault.v1"
    private val slotLocked = "wrapped_locked"
    private val slotOpen = "wrapped_open"
    private val legacySlot = "wrapped"
    private var master: ByteArray? = null

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun ensureKey(alias: String) {
        val ks = keyStore()
        if (!ks.containsAlias(alias)) {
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
    }

    private fun encryptWith(alias: String, plain: ByteArray): String {
        ensureKey(alias)
        val key = keyStore().getKey(alias, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val out = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decryptWith(alias: String, wrapped: String): ByteArray {
        val key = keyStore().getKey(alias, null) as SecretKey
        val bytes = Base64.decode(wrapped, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size))
    }

    private fun tryDecrypt(alias: String, slot: String): ByteArray? {
        val wrapped = prefs.getString(slot, null) ?: return null
        return runCatching { decryptWith(alias, wrapped) }.getOrNull()
    }

    private fun wrap(masterBytes: ByteArray, lockEnabled: Boolean): Boolean = synchronized(this) {
        val targetAlias = if (lockEnabled) lockedAlias else openAlias
        val targetSlot = if (lockEnabled) slotLocked else slotOpen
        val otherSlot = if (lockEnabled) slotOpen else slotLocked
        return try {
            val wrapped = encryptWith(targetAlias, masterBytes)
            val ok = prefs.edit().putString(targetSlot, wrapped).commit()
            if (ok) {
                // Only remove the previous wrapper after the new one is durably stored.
                prefs.edit().remove(otherSlot).remove(legacySlot).commit()
            }
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun dbFile() = context.getDatabasePath("pixkey.db")
    private fun snapshotFile() = context.getDatabasePath("pixkey.db.pre-upgrade")
    private fun snapshotWal() = context.getDatabasePath("pixkey.db.pre-upgrade-wal")

    private fun snapshotBeforeOpen() {
        val db = dbFile()
        if (!db.exists()) return
        val snap = snapshotFile()
        if (snap.exists()) return
        runCatching {
            db.copyTo(snap, overwrite = true)
            val wal = File(db.path + "-wal")
            if (wal.exists()) wal.copyTo(snapshotWal(), overwrite = true)
        }
    }

    private fun restoreSnapshot() {
        val snap = snapshotFile()
        if (!snap.exists()) return
        runCatching {
            val db = dbFile()
            val wal = File(db.path + "-wal")
            val shm = File(db.path + "-shm")
            if (db.exists()) db.delete()
            wal.delete()
            shm.delete()
            snap.copyTo(db, overwrite = true)
            val snapWal = snapshotWal()
            if (snapWal.exists()) snapWal.copyTo(wal, overwrite = true)
        }
    }

    private fun createMaster(): ByteArray {
        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val lock = AppPrefs(context).lockEnabled
        check(wrap(secret, lock)) { "Could not protect the new vault key" }
        master = secret
        return secret
    }

    suspend fun open(): VaultDatabase = withContext(Dispatchers.IO) {
        val lockEnabled = AppPrefs(context).lockEnabled
        val db = dbFile()
        val hasAnySlot = prefs.contains(slotLocked) || prefs.contains(slotOpen) || prefs.contains(legacySlot)
        val masterBytes: ByteArray = when {
            !hasAnySlot && !db.exists() -> createMaster()
            !hasAnySlot && db.exists() -> throw VaultKeyLostException(
                "The vault key is missing. Restore a backup or reset the vault if you still have your backup."
            )
            else -> {
                val primary = if (lockEnabled) listOf(slotLocked to lockedAlias, slotOpen to openAlias) else listOf(slotOpen to openAlias, slotLocked to lockedAlias)
                var found: ByteArray? = null
                for ((slot, alias) in primary) {
                    found = tryDecrypt(alias, slot)
                    if (found != null) break
                }
                if (found == null) {
                    found = tryDecrypt(legacyAlias, legacySlot)
                    if (found == null && (prefs.contains(slotLocked) || prefs.contains(slotOpen)) && keyStore().containsAlias(lockedAlias)) {
                        found = runCatching { decryptWith(lockedAlias, prefs.getString(slotLocked, "") ?: "") }.getOrNull()
                    }
                }
                if (found == null) {
                    throw VaultKeyLostException(
                        "The vault key cannot be unlocked on this device. The encrypted vault was kept unchanged."
                    )
                }
                master = found
                // Complete an interrupted rewrap or upgrade from 0.3.1 in the background of this open.
                val targetSlot = if (lockEnabled) slotLocked else slotOpen
                if (!prefs.contains(targetSlot) || prefs.contains(legacySlot)) {
                    wrap(found, lockEnabled)
                }
                found
            }
        }
        openDatabase(masterBytes)
    }

    private fun openDatabase(passphrase: ByteArray): VaultDatabase {
        snapshotBeforeOpen()
        System.loadLibrary("sqlcipher")
        val db = Room.databaseBuilder(context, VaultDatabase::class.java, "pixkey.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .build()
        return try {
            db.openHelper.writableDatabase
            // Touch the DAO to verify the upgraded schema is readable before we trust the migration.
            kotlinx.coroutines.runBlocking { db.credentials().all() }
            db
        } catch (error: Exception) {
            passphrase.fill(0)
            runCatching { db.close() }
            restoreSnapshot()
            if (error is VaultKeyLostException) throw error
            throw error
        }
    }

    /** Rewrap the current master for a new lock state. Must only be called while unlocked. */
    fun swapLockState(lockEnabled: Boolean): Boolean {
        val current = master ?: return false
        return wrap(current, lockEnabled)
    }

    fun hasMaster(): Boolean = master != null

    fun close() {
        master?.fill(0)
        master = null
    }

    fun fillMaster() {
        master?.fill(0)
    }

    fun hasRollbackSnapshot(): Boolean = snapshotFile().exists()

    fun syncMetadata(entries: List<CredentialRecord>) {
        AppPrefs(context).syncAlertIndex(entries) { parseDetails(it.details) }
    }
}
