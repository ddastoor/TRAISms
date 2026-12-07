package com.example.data.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * 100% offline Doze-aware [AlarmManager] wake-up scheduler for Scheduled SMS (Send Later).
 * Uses `setExactAndAllowWhileIdle` (when exact alarms are allowed) with graceful
 * `setAndAllowWhileIdle` fallback so scheduled SMS messages fire on time even while the
 * device is in deep Doze, complementing the WorkManager safety net.
 */
object ScheduledSmsAlarmScheduler {

    const val ACTION_SCHEDULED_SMS_TRIGGER = "com.traisms.app.action.SCHEDULED_SMS_TRIGGER"
    private const val ALARM_REQUEST_CODE = 760_000_001

    fun buildTriggerPendingIntent(context: Context): PendingIntent {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, ScheduledSmsAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_SMS_TRIGGER
            setPackage(appContext.packageName)
        }
        return PendingIntent.getBroadcast(
            appContext,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleNextAlarm(context: Context, triggerAtMillis: Long) {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = buildTriggerPendingIntent(appContext)
        val safeTriggerAt = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 1_000L)

        runCatching {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                try {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        safeTriggerAt,
                        pendingIntent
                    )
                    return
                } catch (_: SecurityException) {
                    // Fall through to Doze-aware inexact wake-up
                }
            }
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                safeTriggerAt,
                pendingIntent
            )
        }
    }

    fun cancelScheduledAlarm(context: Context) {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        val pendingIntent = buildTriggerPendingIntent(appContext)
        runCatching { alarmManager?.cancel(pendingIntent) }
        runCatching { pendingIntent.cancel() }
    }
}
