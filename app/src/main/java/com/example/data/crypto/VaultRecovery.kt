package com.example.data.crypto

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.example.AppContainer
import java.io.File
import java.security.KeyStore

/**
 * What MySms does when it can no longer unlock its encrypted database: rare, but without this the app would crash
 * at every launch (Android's keystore lost or damaged MySms' key, or the database's key file was damaged).
 *
 * The phone's own SMS store is not affected, so after [startFresh] MySms rebuilds its database from it; what only
 * MySms knew (stars, notes, reminders, rules, locked chats, categories you chose and, when the keystore key itself is
 * gone, settings) comes back by restoring a .trai backup with its passphrase.
 */
object VaultRecovery {

    /** Tests replace the keystore check; production always asks [TinkKeyManager.checkDatabaseKey]. */
    @VisibleForTesting
    @Volatile
    var checkOverride: ((AppContainer) -> DatabaseKeyState)? = null

    fun check(container: AppContainer): DatabaseKeyState =
        checkOverride?.invoke(container) ?: container.tinkKeyManager.checkDatabaseKey()

    /**
     * Removes the parts of MySms' data that can no longer be unlocked, so the next start creates new keys and an
     * empty database. Only call after the person confirmed it; MySms must be restarted afterwards (keys and the
     * database are held open by this process).
     *
     * [DatabaseKeyFailure.KEY_FILE]: the database and its key file go; the keystore key and settings still work, so
     * they stay. [DatabaseKeyFailure.KEYSTORE]: the keyset, the broken keystore entry and the settings encrypted
     * with them go too. MMS attachment files are left alone either way.
     */
    fun startFresh(context: Context, failure: DatabaseKeyFailure) {
        val appContext = context.applicationContext
        appContext.deleteDatabase(TinkKeyManager.DB_FILE_NAME)
        File(appContext.noBackupFilesDir, TinkKeyManager.DB_PASSPHRASE_FILE).delete()
        if (failure == DatabaseKeyFailure.KEYSTORE) {
            appContext.deleteSharedPreferences(TinkKeyManager.KEYSET_PREFERENCES_FILE)
            runCatching {
                val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (keyStore.containsAlias(TinkKeyManager.MASTER_KEY_ALIAS)) {
                    keyStore.deleteEntry(TinkKeyManager.MASTER_KEY_ALIAS)
                }
            }
            File(appContext.noBackupFilesDir, EncryptedSettingsStore.SETTINGS_FILE_NAME).delete()
            File(appContext.noBackupFilesDir, EncryptedSettingsStore.SETTINGS_FILE_NAME + ".unreadable").delete()
        }
    }
}
