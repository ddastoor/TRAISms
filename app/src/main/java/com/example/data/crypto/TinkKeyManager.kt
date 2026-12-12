package com.example.data.crypto

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.io.File
import java.security.SecureRandom

/**
 * Hardware-backed cryptographic key manager using Google Tink (AES-256-GCM)
 * wrapped by the Android Hardware Keystore. Never uses deprecated EncryptedSharedPreferences.
 */
class TinkKeyManager(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    private var cachedAead: Aead? = null

    init {
        AeadConfig.register()
    }

    fun getAead(): Aead {
        cachedAead?.let { return it }
        synchronized(lock) {
            cachedAead?.let { return it }
            val aead = createKeystoreBackedAead()
            cachedAead = aead
            return aead
        }
    }

    private fun hasAndroidKeyStore(): Boolean =
        runCatching { java.security.KeyStore.getInstance("AndroidKeyStore") }.isSuccess

    private fun createKeystoreBackedAead(): Aead {
        return try {
            val handle = AndroidKeysetManager.Builder()
                .withSharedPref(appContext, KEYSET_NAME, KEYSET_PREF_FILE)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
            handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        } catch (e: Exception) {
            if (hasAndroidKeyStore()) {
                throw DatabaseKeyUnavailableException("AndroidKeyStore initialization failed", e)
            }
            // Fallback only for local JVM/Robolectric unit tests where AndroidKeyStore provider is absent
            val handle = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
            handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        }
    }

    /**
     * Generates a cryptographically random 32-byte database passphrase on first launch,
     * encrypts it via Tink AES-256-GCM backed by Android Keystore, and persists ciphertext on disk.
     */
    fun getOrCreateDatabasePassphrase(): ByteArray {
        synchronized(lock) {
            val keyFile = File(appContext.noBackupFilesDir, DB_PASSPHRASE_FILE)
            val aead = getAead()

            if (keyFile.exists() && keyFile.length() > 0L) {
                val encryptedBytes = keyFile.readBytes()
                try {
                    val decrypted = aead.decrypt(encryptedBytes, DB_KEY_ASSOCIATED_DATA)
                    if (decrypted.size == 32) {
                        return decrypted
                    }
                } catch (e: Exception) {
                    val dbExists = appContext.getDatabasePath(DB_FILE_NAME).exists()
                    if (dbExists) {
                        cachedAead = null
                        try {
                            val retried = getAead().decrypt(encryptedBytes, DB_KEY_ASSOCIATED_DATA)
                            if (retried.size == 32) {
                                return retried
                            }
                        } catch (retryErr: Exception) {
                            if (hasAndroidKeyStore()) {
                                throw DatabaseKeyUnavailableException("Unable to unlock database key from Android Keystore", retryErr)
                            }
                        }
                        if (hasAndroidKeyStore()) {
                            throw DatabaseKeyUnavailableException("Unable to unlock database key from Android Keystore", e)
                        }
                    }
                }
            }

            val randomPassphrase = ByteArray(32)
            SecureRandom().nextBytes(randomPassphrase)
            val ciphertext = aead.encrypt(randomPassphrase, DB_KEY_ASSOCIATED_DATA)
            keyFile.parentFile?.mkdirs()
            keyFile.writeBytes(ciphertext)
            return randomPassphrase
        }
    }

    /**
     * Whether MySms' encrypted database can be unlocked, without creating or changing anything that exists: the
     * keystore-backed key must load, and an existing database's key file must decrypt. Checked before the inbox
     * opens, so a lost key shows the recovery screen instead of crashing MySms at every launch.
     */
    fun checkDatabaseKey(): DatabaseKeyState {
        // JVM/Robolectric tests have no AndroidKeyStore; their fallback key only lives as long as the process.
        if (!hasAndroidKeyStore()) return DatabaseKeyState.Ok
        val aead = try {
            getAead()
        } catch (e: Exception) {
            return DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEYSTORE, e)
        }
        val databaseExists = appContext.getDatabasePath(DB_FILE_NAME).exists()
        if (!databaseExists) return DatabaseKeyState.Ok // nothing to unlock yet: a new key is made on first open
        val keyFile = File(appContext.noBackupFilesDir, DB_PASSPHRASE_FILE)
        if (!keyFile.exists() || keyFile.length() == 0L) {
            // A database without its key file can never be opened again: a new key would not match it.
            return DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEY_FILE, null)
        }
        return try {
            val passphrase = aead.decrypt(keyFile.readBytes(), DB_KEY_ASSOCIATED_DATA)
            val usable = passphrase.size == 32
            passphrase.fill(0)
            if (usable) DatabaseKeyState.Ok else DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEY_FILE, null)
        } catch (e: Exception) {
            DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEY_FILE, e)
        }
    }

    companion object {
        /** MySms' encrypted database file (TraiSmsDatabase's DB_NAME). */
        internal const val DB_FILE_NAME = "traisms_encrypted_vault.db"
        internal const val KEYSET_PREFERENCES_FILE = "traisms_tink_keyset_store"
        internal const val MASTER_KEY_ALIAS = "traisms_hardware_master_key_v1"
        private const val KEYSET_NAME = "traisms_tink_master_keyset_v1"
        private const val KEYSET_PREF_FILE = KEYSET_PREFERENCES_FILE
        private const val MASTER_KEY_URI = "android-keystore://traisms_hardware_master_key_v1"
        internal const val DB_PASSPHRASE_FILE = "traisms_sqlcipher_passphrase.enc"
        private val DB_KEY_ASSOCIATED_DATA = "traisms_sqlcipher_db_v1".toByteArray(Charsets.UTF_8)
    }
}

/** Why MySms' database can't be unlocked. */
enum class DatabaseKeyFailure {
    /** Android's keystore no longer has (or can't use) the key that protects MySms' keys. */
    KEYSTORE,

    /** The keystore works, but the database's own key file is missing or damaged. */
    KEY_FILE
}

sealed interface DatabaseKeyState {
    data object Ok : DatabaseKeyState
    data class Unavailable(val failure: DatabaseKeyFailure, val cause: Throwable?) : DatabaseKeyState
}

/** The key that unlocks MySms' encrypted database can't be loaded on this phone. */
class DatabaseKeyUnavailableException(message: String, cause: Throwable?) : IllegalStateException(message, cause)
