package com.example.data.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class ThreadSnoozePreset(val label: String) {
    PLUS_3H("Later today (+3h)"),
    TONIGHT_7PM("Tonight 7:00 PM"),
    TOMORROW_9AM("Tomorrow 9:00 AM"),
    NEXT_MONDAY_9AM("Next Monday 9:00 AM")
}

/**
 * 100% offline AlarmManager scheduler for Snoozed Threads (Feature #3).
 * Uses the existing non-exported [SmsReminderReceiver] with `FLAG_IMMUTABLE` and graceful
 * inexact fallback when exact-alarm permission is unavailable.
 */
object ThreadSnoozeScheduler {

    private const val SNOOZE_REQUEST_BASE = 810_000_000
    private const val SNOOZE_REQUEST_SPAN = 10_000_000

    fun requestCodeForThread(threadKey: String): Int {
        val positiveHash = threadKey.hashCode() and 0x7FFFFFFF
        return SNOOZE_REQUEST_BASE + (positiveHash % SNOOZE_REQUEST_SPAN)
    }

    fun computePresetWakeUpMillis(
        preset: ThreadSnoozePreset,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return when (preset) {
            ThreadSnoozePreset.PLUS_3H -> nowMillis + 3L * 60L * 60L * 1000L
            ThreadSnoozePreset.TONIGHT_7PM -> {
                cal.set(Calendar.HOUR_OF_DAY, 19)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                if (cal.timeInMillis <= nowMillis + 5L * 60_000L) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                cal.timeInMillis
            }
            ThreadSnoozePreset.TOMORROW_9AM -> {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, 9)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            ThreadSnoozePreset.NEXT_MONDAY_9AM -> {
                val daysUntilMon = ((Calendar.MONDAY - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7).let {
                    if (it == 0) 7 else it
                }
                cal.add(Calendar.DAY_OF_YEAR, daysUntilMon)
                cal.set(Calendar.HOUR_OF_DAY, 9)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
        }
    }

    fun formatWakeUpLabel(wakeUpMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val targetCal = Calendar.getInstance().apply { timeInMillis = wakeUpMillis }
        val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        val isSameDay = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
        if (isSameDay) return "Today, ${timeFmt.format(Date(wakeUpMillis))}"

        val tomorrowCal = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val isTomorrow = tomorrowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
            tomorrowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
        if (isTomorrow) return "Tomorrow, ${timeFmt.format(Date(wakeUpMillis))}"

        val dateFmt = SimpleDateFormat("EEE, d MMM • h:mm a", Locale.getDefault())
        return dateFmt.format(Date(wakeUpMillis))
    }

    fun scheduleSnoozeWakeUp(context: Context, threadKey: String, wakeUpMillis: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = buildPendingIntent(context, threadKey)
        val triggerAt = maxOf(wakeUpMillis, System.currentTimeMillis() + 5_000L)
        runCatching {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
            } else {
                true
            }
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }.onFailure {
            runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
        }
    }

    fun cancelSnoozeWakeUp(context: Context, threadKey: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = buildPendingIntent(context, threadKey)
        runCatching { alarmManager.cancel(pi) }
        runCatching { pi.cancel() }
    }

    private fun buildPendingIntent(context: Context, threadKey: String): PendingIntent {
        val intent = Intent(context, SmsReminderReceiver::class.java).apply {
            action = SmsNotificationHelper.ACTION_THREAD_SNOOZE_WAKEUP
            putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, threadKey)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeForThread(threadKey),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
