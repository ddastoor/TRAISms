package com.example

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import android.util.Log
import androidx.work.Configuration
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.crypto.TinkKeyManager
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SmsRepository
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.OfflineSmsMlClassifier
import com.example.domain.classifier.RegionProfileDetector
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmsCategorizationPipeline
import com.example.worker.WorkScheduler
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val tinkKeyManager by lazy { TinkKeyManager(appContext) }
    val settingsStore by lazy { EncryptedSettingsStore(appContext, tinkKeyManager) }
    val database by lazy { TraiSmsDatabase.getInstance(appContext, tinkKeyManager) }
    val regionDetector by lazy { RegionProfileDetector(appContext) }
    val mlClassifier by lazy { OfflineSmsMlClassifier(appContext) }
    val intentClassifier by lazy { LiteRtSmsIntentClassifier(appContext) }
    val pipeline by lazy { SmsCategorizationPipeline(mlClassifier) }
    val contactCache by lazy { ContactLookupCache(appContext) }
    val systemSmsHelper by lazy { SystemSmsHelper(appContext) }
    val notificationHelper by lazy { SmsNotificationHelper(appContext) }
    val workScheduler by lazy { WorkScheduler(appContext) }

    val smsRepository by lazy {
        SmsRepository(
            context = appContext,
            smsDao = database.smsDao(),
            senderRuleDao = database.senderRuleDao(),
            settingsStore = settingsStore,
            regionDetector = regionDetector,
            pipeline = pipeline,
            contactCache = contactCache,
            systemSmsHelper = systemSmsHelper,
            notificationHelper = notificationHelper,
            database = database
        )
    }
}

class TraiSmsApp : Application(), Configuration.Provider {

    /**
     * WorkManager starts on demand with this configuration (its automatic start-up is removed in the manifest). If
     * its own data store can't be opened (storage full or damaged), WorkManager would otherwise crash MySms at every
     * launch; with the handler MySms opens normally and only background jobs (cleanups, birthday wishes, scheduled backups)
     * pause until the storage works again.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setInitializationExceptionHandler { error ->
                Log.e(TAG, "WorkManager can't open its data store; background jobs are paused", error)
            }
            .build()

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        enableDebugStrictModeIfApplicable()
        container = AppContainer(this)
        SmartEntityExtractor.attachIntentClassifier(container.intentClassifier)

        startupJobs += appScope.launch {
            runCatching {
                val settings = container.settingsStore.getSettingsSnapshot()
                container.workScheduler.syncAutoDeleteWork(settings)
                container.workScheduler.syncTrashCleanupSchedule(settings.effectiveTrashAutoDeleteDays())
                container.workScheduler.syncPromotionalCleanupSchedule(settings.promoAutoDeleteDays)
                container.workScheduler.syncOtpCleanupSchedule(settings.otpAutoDeleteDays)
                container.workScheduler.syncBackupSchedule(settings.backupSchedule, settings.customBackupDays)
                // Money & Bills, Automation & Digest and Trips & Parcels were removed: clear what they left behind.
                WorkScheduler.cancelRemovedFeatureWork(this@TraiSmsApp)
                SmsNotificationHelper.deleteRemovedFeatureChannels(this@TraiSmsApp)
                container.smsRepository.purgeExpiredTrashedMessages(settings.effectiveTrashAutoDeleteDays())
                container.smsRepository.retireScheduledSending()
                container.smsRepository.syncPendingReminders()
                container.smsRepository.syncPendingSnoozedThreads()
                container.smsRepository.recoverStaleSendingMessages()
                container.smsRepository.migrateLegacyBrandLockRuleKeys()
                container.smsRepository.expireTimedMutes()
                container.smsRepository.reconcileSharingAndSystemBlocks()
                WorkScheduler.syncBirthdayWishSchedule(this@TraiSmsApp, settings.birthdayWishesEnabled)
            }
        }
    }

    companion object {
        private const val TAG = "TraiSmsApp"

        /**
         * The start-up housekeeping of every TraiSmsApp this process created: one on a phone, but one per test under
         * Robolectric, where an earlier test's housekeeping can still be running when the next test starts.
         */
        private val startupJobs = CopyOnWriteArrayList<Job>()

        /** Waits for all start-up housekeeping, so tests that touch the same schedules don't race it. */
        internal suspend fun awaitStartupHousekeeping() {
            startupJobs.forEach { it.join() }
        }
    }

    private fun enableDebugStrictModeIfApplicable() {
        if (!BuildConfig.DEBUG) return
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectCustomSlowCalls()
                .penaltyLog()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedSqlLiteObjects()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .detectFileUriExposure()
                .penaltyLog()
                .build()
        )
    }
}
