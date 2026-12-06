package com.example.data.sms

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.example.MainActivity
import com.example.data.db.SmsReminderEntity
import com.example.data.db.SmsReminderStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class DueSmsReminderEvent(
    val reminderId: Long,
    val messageId: Long,
    val threadKey: String,
    val senderDisplay: String,
    val messageSnippet: String,
    val noteText: String,
    val remindAtMillis: Long
)

/**
 * 100% offline AlarmManager scheduler, multi-OEM Clock/Calendar launcher, and foreground due-event
 * broadcaster for per-SMS reminders. Mirrors MyPhone's proven multi-tier AlarmManager strategy
 * while strictly using FLAG_IMMUTABLE PendingIntents and zero network access.
 */
object SmsReminderScheduler {

    private const val PREFS_NAME = "traisms_reminder_alerts"
    private const val KEY_PREFIX_ALERTED = "alerted_"
    private const val OVERDUE_CATCHUP_WINDOW_MS = 12L * 60L * 60L * 1000L
    private const val ALARM_REQUEST_CODE_BASE = 700_000_000
    private const val ALARM_REQUEST_CODE_SPAN = 50_000_000L

    private val _dueReminderEvents = MutableSharedFlow<DueSmsReminderEvent>(extraBufferCapacity = 8)
    val dueReminderEvents: SharedFlow<DueSmsReminderEvent> = _dueReminderEvents.asSharedFlow()

    fun computeTonight8PmMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 20)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun buildMessageSnippet(body: String, mmsSubject: String? = null, maxLength: Int = 140): String {
        val raw = body.trim().ifBlank { mmsSubject?.trim().orEmpty() }
            .replace(Regex("\\s+"), " ")
        if (raw.length <= maxLength) return raw
        return raw.take(maxLength - 1).trimEnd() + "…"
    }

    fun buildReminderSummaryLabel(
        senderDisplay: String,
        messageSnippet: String,
        noteText: String
    ): String {
        val cleanSender = senderDisplay.trim().ifBlank { "SMS" }
        val cleanNote = noteText.trim()
        val cleanSnippet = messageSnippet.trim()
        return buildString {
            append("SMS: ")
            append(cleanSender)
            if (cleanNote.isNotEmpty()) {
                append(" — ")
                append(cleanNote)
            } else if (cleanSnippet.isNotEmpty()) {
                append(" — ")
                append(cleanSnippet)
            }
        }.take(100)
    }

    fun buildCalendarDescription(
        senderDisplay: String,
        messageSnippet: String,
        noteText: String
    ): String = buildString {
        append("SMS from ")
        append(senderDisplay.trim().ifBlank { "Sender" })
        if (noteText.isNotBlank()) {
            append("\nNote: ")
            append(noteText.trim())
        }
        if (messageSnippet.isNotBlank()) {
            append("\nMessage: ")
            append(messageSnippet.trim())
        }
    }

    fun formatCompactPillTime(
        remindAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        if (remindAtMillis <= nowMillis) return "Overdue"
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val targetCal = Calendar.getInstance().apply { timeInMillis = remindAtMillis }
        val sameDay = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == targetCal.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "h:mm a" else "d MMM, h:mm a"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(remindAtMillis))
    }

    fun formatFullReminderTime(remindAtMillis: Long): String =
        SimpleDateFormat("EEE, dd MMM yyyy • h:mm a", Locale.getDefault()).format(Date(remindAtMillis))

    fun alarmRequestCode(reminderId: Long): Int =
        ALARM_REQUEST_CODE_BASE + ((reminderId.coerceAtLeast(1L) - 1L) % ALARM_REQUEST_CODE_SPAN).toInt()

    fun buildTriggerPendingIntent(context: Context, reminder: SmsReminderEntity): PendingIntent {
        val appContext = context.applicationContext
        val intent = Intent(appContext, SmsReminderReceiver::class.java).apply {
            action = SmsNotificationHelper.ACTION_REMINDER_TRIGGER
            setPackage(appContext.packageName)
            putExtra(SmsNotificationHelper.EXTRA_REMINDER_ID, reminder.id)
            putExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, reminder.messageId)
            putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, reminder.threadKey)
            putExtra(SmsNotificationHelper.EXTRA_SENDER_TITLE, reminder.senderDisplay)
            putExtra(SmsNotificationHelper.EXTRA_REMINDER_SNIPPET, reminder.messageSnippet)
            putExtra(SmsNotificationHelper.EXTRA_REMINDER_NOTE, reminder.noteText)
            putExtra(SmsNotificationHelper.EXTRA_REMINDER_AT_MILLIS, reminder.remindAtMillis)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(reminder.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildCancelPendingIntent(context: Context, reminderId: Long): PendingIntent {
        val appContext = context.applicationContext
        val intent = Intent(appContext, SmsReminderReceiver::class.java).apply {
            action = SmsNotificationHelper.ACTION_REMINDER_TRIGGER
            setPackage(appContext.packageName)
            putExtra(SmsNotificationHelper.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(reminderId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildShowActivityPendingIntent(context: Context, reminder: SmsReminderEntity): PendingIntent {
        val appContext = context.applicationContext
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, reminder.threadKey)
            putExtra(SmsNotificationHelper.EXTRA_FOCUS_MESSAGE_ID, reminder.messageId)
            putExtra(SmsNotificationHelper.EXTRA_COMPLETE_REMINDER_ID, reminder.id)
        }
        return PendingIntent.getActivity(
            appContext,
            SmsNotificationHelper.reminderRequestCodeForSlot(reminder.id, 3),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleReminder(context: Context, reminder: SmsReminderEntity) {
        if (reminder.id <= 0L || reminder.status != SmsReminderStatus.PENDING) return
        val appContext = context.applicationContext
        clearAlertedMark(appContext, reminder.id)
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val triggerIntent = buildTriggerPendingIntent(appContext, reminder)
        val showIntent = buildShowActivityPendingIntent(appContext, reminder)
        val triggerAt = reminder.remindAtMillis.coerceAtLeast(System.currentTimeMillis() + 1_000L)

        runCatching {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                try {
                    alarmManager.setAlarmClock(
                        AlarmManager.AlarmClockInfo(triggerAt, showIntent),
                        triggerIntent
                    )
                    return
                } catch (_: SecurityException) {
                    // Fall through to setExactAndAllowWhileIdle / inexact
                }
                try {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        triggerIntent
                    )
                    return
                } catch (_: SecurityException) {
                    // Fall through to inexact alarm
                }
            }
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                triggerIntent
            )
        }
    }

    fun cancelReminder(context: Context, reminderId: Long) {
        if (reminderId <= 0L) return
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        val cancelIntent = buildCancelPendingIntent(appContext, reminderId)
        runCatching { alarmManager?.cancel(cancelIntent) }
        runCatching { cancelIntent.cancel() }
        SmsNotificationHelper.cancelSmsReminderNotification(appContext, reminderId)
        clearAlertedMark(appContext, reminderId)
    }

    fun fireReminderAlert(
        context: Context,
        reminder: SmsReminderEntity,
        redactPreviewForAppLock: Boolean,
        notificationHelper: SmsNotificationHelper? = null
    ): Boolean {
        if (reminder.id <= 0L || reminder.status != SmsReminderStatus.PENDING) return false
        val appContext = context.applicationContext
        if (wasAlreadyAlerted(appContext, reminder.id, reminder.remindAtMillis)) {
            return false
        }
        markAlerted(appContext, reminder.id, reminder.remindAtMillis)

        vibrateOnce(appContext)
        val helper = notificationHelper ?: SmsNotificationHelper(appContext)
        helper.postSmsReminderNotification(
            reminderId = reminder.id,
            messageId = reminder.messageId,
            threadKey = reminder.threadKey,
            senderDisplay = reminder.senderDisplay,
            messageSnippet = reminder.messageSnippet,
            noteText = reminder.noteText,
            remindAtMillis = reminder.remindAtMillis,
            redactPreviewForAppLock = redactPreviewForAppLock
        )

        _dueReminderEvents.tryEmit(
            DueSmsReminderEvent(
                reminderId = reminder.id,
                messageId = reminder.messageId,
                threadKey = reminder.threadKey,
                senderDisplay = reminder.senderDisplay,
                messageSnippet = reminder.messageSnippet,
                noteText = reminder.noteText,
                remindAtMillis = reminder.remindAtMillis
            )
        )
        return true
    }

    fun syncPendingReminders(
        context: Context,
        pendingReminders: List<SmsReminderEntity>,
        redactPreviewForAppLock: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        notificationHelper: SmsNotificationHelper? = null
    ) {
        val appContext = context.applicationContext
        for (reminder in pendingReminders) {
            if (reminder.status != SmsReminderStatus.PENDING) continue
            if (reminder.remindAtMillis > nowMillis) {
                scheduleReminder(appContext, reminder)
            } else if ((nowMillis - reminder.remindAtMillis) <= OVERDUE_CATCHUP_WINDOW_MS) {
                fireReminderAlert(
                    context = appContext,
                    reminder = reminder,
                    redactPreviewForAppLock = redactPreviewForAppLock,
                    notificationHelper = notificationHelper
                )
            }
        }
    }

    fun buildSystemClockAlarmIntent(
        context: Context,
        triggerAtMillis: Long,
        label: String
    ): Intent {
        val cal = Calendar.getInstance().apply { timeInMillis = triggerAtMillis }
        return Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, cal.get(Calendar.HOUR_OF_DAY))
            putExtra(AlarmClock.EXTRA_MINUTES, cal.get(Calendar.MINUTE))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.take(100))
            putExtra(AlarmClock.EXTRA_VIBRATE, true)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun launchSystemClockAlarm(
        context: Context,
        triggerAtMillis: Long,
        label: String
    ): Boolean {
        val intent = buildSystemClockAlarmIntent(context, triggerAtMillis, label)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun buildCalendarEventIntent(
        context: Context,
        title: String,
        description: String,
        startMillis: Long
    ): Intent {
        val endMillis = startMillis + 30L * 60L * 1000L
        return Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title.take(120))
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            putExtra(CalendarContract.Events.HAS_ALARM, 1)
            putExtra(CalendarContract.Reminders.MINUTES, 0)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun launchAddReminderToCalendar(
        context: Context,
        title: String,
        description: String,
        startMillis: Long
    ): Boolean {
        val intent = buildCalendarEventIntent(context, title, description, startMillis)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun vibrateOnce(context: Context) {
        runCatching {
            val pattern = longArrayOf(0L, 250L, 120L, 250L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(VibratorManager::class.java)
                vibratorManager?.defaultVibrator?.vibrate(
                    VibrationEffect.createWaveform(pattern, -1)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(pattern, -1)
                }
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    internal fun wasAlreadyAlerted(context: Context, reminderId: Long, remindAtMillis: Long): Boolean =
        prefs(context).getLong("$KEY_PREFIX_ALERTED$reminderId", -1L) == remindAtMillis

    private fun markAlerted(context: Context, reminderId: Long, remindAtMillis: Long) {
        prefs(context).edit().putLong("$KEY_PREFIX_ALERTED$reminderId", remindAtMillis).apply()
    }

    internal fun clearAlertedMark(context: Context, reminderId: Long) {
        prefs(context).edit().remove("$KEY_PREFIX_ALERTED$reminderId").apply()
    }
}
