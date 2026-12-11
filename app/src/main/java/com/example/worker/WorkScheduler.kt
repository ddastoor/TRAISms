package com.example.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupSchedule
import com.example.data.db.SmsCategory
import com.example.data.sms.ScheduledSmsAlarmScheduler
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Configures periodic offline WorkManager jobs (zero network constraints).
 */
class WorkScheduler(context: Context) {

    private val appContext = context.applicationContext

    private val offlineConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
        .build()

    fun syncPromotionalCleanupSchedule(promoAutoDeleteDays: Int) {
        val workManager = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        if (promoAutoDeleteDays <= 0) {
            workManager.cancelUniqueWork(PromotionalCleanupWorker.UNIQUE_WORK_NAME)
            return
        }

        val request = PeriodicWorkRequestBuilder<PromotionalCleanupWorker>(12, TimeUnit.HOURS)
            .setConstraints(offlineConstraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PromotionalCleanupWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun syncOtpCleanupSchedule(otpAutoDeleteDays: Int) {
        val workManager = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        if (otpAutoDeleteDays <= 0) {
            workManager.cancelUniqueWork(OtpCleanupWorker.UNIQUE_WORK_NAME)
            return
        }

        val request = PeriodicWorkRequestBuilder<OtpCleanupWorker>(12, TimeUnit.HOURS)
            .setConstraints(offlineConstraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            OtpCleanupWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun syncAutoDeleteWork(settings: AppSettings) {
        syncAutoDeleteWork(appContext, settings)
    }

    fun syncTrashCleanupSchedule(trashAutoDeleteDays: Int) {
        syncTrashCleanupSchedule(appContext, trashAutoDeleteDays)
    }

    fun syncDailyDigestSchedule(enabled: Boolean, hourOfDay: Int, minute: Int, realign: Boolean = false) {
        syncDailyDigestSchedule(appContext, enabled, hourOfDay, minute, realign)
    }

    fun syncBackupSchedule(schedule: BackupSchedule, customDays: Int) {
        val workManager = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        val intervalDays = when (schedule) {
            BackupSchedule.OFF -> 0
            BackupSchedule.CUSTOM -> customDays.coerceIn(1, 365)
            else -> schedule.intervalDays
        }

        if (intervalDays <= 0) {
            workManager.cancelUniqueWork(ScheduledBackupWorker.UNIQUE_WORK_NAME)
            return
        }

        val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(
            intervalDays.toLong(),
            TimeUnit.DAYS
        )
            .setConstraints(offlineConstraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            ScheduledBackupWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun scheduleScheduledSms(triggerAtMillis: Long) {
        scheduleScheduledSms(appContext, triggerAtMillis)
    }

    fun cancelScheduledSms() {
        cancelScheduledSms(appContext)
    }

    companion object {
        fun cancelScheduledSms(context: Context) {
            ScheduledSmsAlarmScheduler.cancelScheduledAlarm(context)
            val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
            workManager.cancelUniqueWork(ScheduledSmsWorker.UNIQUE_WORK_NAME)
        }
        fun syncAutoDeleteWork(context: Context, settings: AppSettings) {
            val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
            val anyEnabled = SmsCategory.entries.any { settings.autoDeleteDaysFor(it) > 0 }
            if (!anyEnabled) {
                workManager.cancelUniqueWork(AutoDeleteCleanupWorker.UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()
            val request = PeriodicWorkRequestBuilder<AutoDeleteCleanupWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            workManager.enqueueUniquePeriodicWork(
                AutoDeleteCleanupWorker.UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun syncTrashCleanupSchedule(context: Context, trashAutoDeleteDays: Int) {
            val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
            if (trashAutoDeleteDays <= 0) {
                workManager.cancelUniqueWork(TrashCleanupWorker.UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()
            val request = PeriodicWorkRequestBuilder<TrashCleanupWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            workManager.enqueueUniquePeriodicWork(
                TrashCleanupWorker.UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun scheduleScheduledSms(context: Context, triggerAtMillis: Long) {
            // Primary Doze-proof exact wake-up via AlarmManager
            ScheduledSmsAlarmScheduler.scheduleNextAlarm(context, triggerAtMillis)
            // Secondary WorkManager safety net (offline-only, survives process death;
            // 2s minimum cushion avoids redundant simultaneous wake-up with AlarmManager)
            val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
            val delayMillis = (triggerAtMillis - System.currentTimeMillis()).coerceAtLeast(2_000L)
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()
            val request = OneTimeWorkRequestBuilder<ScheduledSmsWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .build()
            workManager.enqueueUniqueWork(
                ScheduledSmsWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun computeDailyDigestInitialDelayMillis(
            hourOfDay: Int,
            minute: Int,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            val safeHour = hourOfDay.coerceIn(0, 23)
            val safeMinute = minute.coerceIn(0, 59)
            val target = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, safeHour)
                set(Calendar.MINUTE, safeMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= nowMillis) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            return (target.timeInMillis - nowMillis).coerceAtLeast(60_000L)
        }

        /**
         * [realign] = true re-anchors the 24 h period to [hourOfDay]:[minute] (time setting changed, clock/time zone
         * changed, app updated). Routine calls (every process start, boot) use KEEP: with UPDATE, WorkManager keeps
         * the original enqueue time and adds the freshly computed delay to it, so a cold start fired the digest
         * early, and after its first run hour/minute changes were ignored for good.
         */
        fun syncDailyDigestSchedule(
            context: Context,
            enabled: Boolean,
            hourOfDay: Int,
            minute: Int,
            realign: Boolean = false
        ) {
            val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
            if (!enabled) {
                workManager.cancelUniqueWork(DailyDigestWorker.UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()
            val initialDelayMs = computeDailyDigestInitialDelayMillis(hourOfDay, minute)
            val request = PeriodicWorkRequestBuilder<DailyDigestWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                .setConstraints(constraints)
                .build()
            workManager.enqueueUniquePeriodicWork(
                DailyDigestWorker.UNIQUE_WORK_NAME,
                if (realign) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
