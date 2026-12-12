package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import com.example.MainActivity
import com.example.R
import com.example.TraiSmsApp
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.OtpClipboardHelper
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SmsReminderScheduler
import com.example.domain.automation.DailyDigestEngine
import com.example.domain.classifier.PhoneAndSenderNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WidgetDashboardSnapshot(
    val latestOtpCode: String? = null,
    val latestOtpMessageId: Long? = null,
    val latestOtpThreadKey: String? = null,
    val latestOtpSender: String? = null,
    val latestOtpTimestampMillis: Long? = null,
    val nextReminderId: Long? = null,
    val nextReminderSender: String? = null,
    val nextReminderNote: String? = null,
    val nextReminderAtMillis: Long? = null,
    val pendingReminderCount: Int = 0,
    val unreadPersonalCount: Int = 0,
    val appLockEnabled: Boolean = false,
    /** "Today" line: parcels out for delivery today and bills due / overdue. */
    val parcelsArrivingToday: Int = 0,
    val billsDueCount: Int = 0
)

/** "Today • 1 parcel arriving • 2 bills due" (or "Today • Nothing due"). */
fun formatWidgetTodayLine(parcels: Int, bills: Int): String {
    val parts = buildList {
        if (parcels > 0) add(if (parcels == 1) "1 parcel arriving" else "$parcels parcels arriving")
        if (bills > 0) add(if (bills == 1) "1 bill due" else "$bills bills due")
    }
    return if (parts.isEmpty()) "Today • Nothing due" else "Today • " + parts.joinToString(" • ")
}

/**
 * 100% offline Home-Screen Widget showing:
 * - Unread Personal SMS count
 * - Latest active OTP with 1-tap Copy (without opening the app)
 * - Next due SMS Reminder (1-tap jump to Reminders)
 *
 * Automatically redacts OTP digits and reminder text when Biometric/PIN App Lock is enabled.
 */
class TraiSmsHomeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        widgetScope.launch {
            try {
                kotlinx.coroutines.withTimeout(8_500L) {
                    updateWidgetsNow(context.applicationContext, appWidgetManager, appWidgetIds)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep widget updates crash-free across OEM launchers
            } finally {
                runCatching { pendingResult.finish() }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        when (action) {
            ACTION_WIDGET_REFRESH -> {
                val appContext = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appContext)
                val ids = mgr.getAppWidgetIds(ComponentName(appContext, TraiSmsHomeWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val pendingResult = goAsync()
                widgetScope.launch {
                    try {
                        kotlinx.coroutines.withTimeout(8_500L) {
                            updateWidgetsNow(appContext, mgr, ids)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { pendingResult.finish() }
                    }
                }
            }
            ACTION_WIDGET_COPY_OTP -> {
                val otp = intent.getStringExtra(EXTRA_OTP_CODE)?.trim().orEmpty()
                val msgId = intent.getLongExtra(EXTRA_OTP_MESSAGE_ID, -1L)
                val threadKey = intent.getStringExtra(EXTRA_OTP_THREAD_KEY)?.trim().orEmpty()
                if (otp.isEmpty() || (msgId <= 0L && threadKey.isEmpty())) return
                val appContext = context.applicationContext
                val pendingResult = goAsync()
                widgetScope.launch {
                    try {
                        kotlinx.coroutines.withTimeout(8_500L) {
                            handleCopyOtpAction(appContext, otp, msgId, threadKey)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { pendingResult.finish() }
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_WIDGET_COPY_OTP = "com.traisms.app.action.WIDGET_COPY_OTP"
        const val ACTION_WIDGET_REFRESH = "com.traisms.app.action.WIDGET_REFRESH"
        const val ACTION_WIDGET_OPEN = "com.traisms.app.action.WIDGET_OPEN"
        private const val WIDGET_PI_BASE = 820_000_000

        const val EXTRA_OTP_CODE = "extra_widget_otp_code"
        const val EXTRA_OTP_MESSAGE_ID = "extra_widget_otp_message_id"
        const val EXTRA_OTP_THREAD_KEY = "extra_widget_otp_thread_key"

        const val EXTRA_WIDGET_DESTINATION = "extra_widget_destination"
        const val WIDGET_DEST_MESSAGES = "messages"
        const val WIDGET_DEST_PERSONAL = "personal"
        const val WIDGET_DEST_REMINDERS = "reminders"

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal suspend fun handleCopyOtpAction(
            appContext: Context,
            otp: String,
            messageId: Long,
            threadKey: String
        ) {
            val app = appContext as? TraiSmsApp ?: return
            // Fail closed if EncryptedSettingsStore cannot be read
            val settings = runCatching { app.container.settingsStore.getSettingsSnapshot() }
                .getOrElse { AppSettings(appLockEnabled = true) }
            if (settings.appLockEnabled) {
                showMainThreadToast(appContext, "Unlock MySms to copy OTP")
                return
            }
            val db = app.container.database
            val hiddenKeys = runCatching {
                val locked = db.lockedThreadDao().getAllLockedThreads().map { it.threadKey }
                val blocked = db.blockedSenderDao().getAllBlockedSenders().map { it.threadKey }
                (locked + blocked).toHashSet()
            }.getOrElse {
                showMainThreadToast(appContext, "Unlock MySms to copy OTP")
                return
            }
            if (threadKey.isNotEmpty() && threadKey in hiddenKeys) {
                showMainThreadToast(appContext, "Unlock MySms to copy OTP")
                return
            }
            // Validate against Room when messageId or threadKey is provided so spoofed/locked OTP broadcasts are rejected
            val verifiedOtp = if (messageId > 0L) {
                val msg = runCatching { db.smsDao().getMessageById(messageId) }.getOrNull()
                if (msg == null || msg.isTrashed || msg.threadKey in hiddenKeys) return
                msg.extractedOtp?.trim()?.takeIf { it == otp } ?: return
            } else if (threadKey.isNotEmpty()) {
                val matchesThread = runCatching {
                    db.smsDao().getMessagesInThreadSnapshot(threadKey)
                        .any { !it.isTrashed && it.extractedOtp?.trim() == otp }
                }.getOrDefault(false)
                if (!matchesThread) return
                otp
            } else {
                val latest = runCatching { db.smsDao().getLatestActiveOtpMessage() }.getOrNull()
                if (latest != null && latest.threadKey !in hiddenKeys) {
                    latest.extractedOtp?.trim()?.takeIf { it == otp } ?: otp
                } else {
                    otp
                }
            }
            OtpClipboardHelper.copyOtpToClipboard(
                context = appContext,
                otpCode = verifiedOtp,
                autoClear = settings.autoClearOtpClipboard
            )
            if (settings.markOtpReadOnCopy) {
                runCatching {
                    if (messageId > 0L) {
                        app.container.smsRepository.markMessageAsRead(messageId)
                    } else if (threadKey.isNotEmpty()) {
                        app.container.smsRepository.markThreadAsRead(threadKey)
                    }
                }
            }
            val toastText = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                "OTP copied"
            } else {
                "OTP $verifiedOtp copied"
            }
            showMainThreadToast(appContext, toastText)
            val mgr = AppWidgetManager.getInstance(appContext)
            val ids = mgr.getAppWidgetIds(ComponentName(appContext, TraiSmsHomeWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                updateWidgetsNow(appContext, mgr, ids)
            }
        }

        private fun showMainThreadToast(context: Context, text: String) {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                }
            }
        }

        suspend fun loadSnapshotFromDatabase(
            database: TraiSmsDatabase,
            settings: AppSettings
        ): WidgetDashboardSnapshot {
            val hiddenKeysResult = runCatching {
                val locked = database.lockedThreadDao().getAllLockedThreads().map { it.threadKey }
                val blocked = database.blockedSenderDao().getAllBlockedSenders().map { it.threadKey }
                (locked + blocked).toHashSet()
            }
            if (hiddenKeysResult.isFailure) {
                return WidgetDashboardSnapshot(appLockEnabled = true)
            }
            val hiddenKeys = hiddenKeysResult.getOrDefault(emptySet())

            val unreadPersonal = runCatching {
                if (hiddenKeys.isEmpty()) {
                    database.smsDao().countUnreadInCategory(SmsCategory.PERSONAL)
                } else {
                    database.smsDao().getActiveMessagesByCategory(SmsCategory.PERSONAL)
                        .count { !it.isRead && it.isIncoming && !it.isHiddenReaction && it.threadKey !in hiddenKeys }
                }
            }.getOrDefault(0)

            val pendingReminders = runCatching {
                database.smsReminderDao().getActivePendingReminders()
                    .filterNot { it.threadKey in hiddenKeys }
            }.getOrDefault(emptyList())

            // Today: reuse the Daily Digest maths on the last 45 days (counts only, so it is fine under App Lock).
            val today = runCatching {
                val since = System.currentTimeMillis() - TODAY_LOOKBACK_MILLIS
                val recent = database.smsDao().getNonTrashedMessagesSince(since).filterNot { it.threadKey in hiddenKeys }
                DailyDigestEngine.buildDigest(
                    messages = recent,
                    billStates = database.billPaymentStateDao().getAllStates().associateBy { it.messageId },
                    parcelStates = database.parcelDeliveryStateDao().getAllStates().associateBy { it.messageId },
                    pendingReminders = pendingReminders,
                    notABillRules = settings.notABillRules
                )
            }.getOrNull()
            val parcelsToday = today?.outForDeliveryCount ?: 0
            val billsDue = today?.billsAttentionCount ?: 0

            if (settings.appLockEnabled) {
                return WidgetDashboardSnapshot(
                    pendingReminderCount = pendingReminders.size,
                    unreadPersonalCount = unreadPersonal,
                    appLockEnabled = true,
                    parcelsArrivingToday = parcelsToday,
                    billsDueCount = billsDue
                )
            }

            val latestOtpMsg = runCatching {
                database.smsDao().getLatestActiveOtpMessage()
                    ?.takeUnless { it.threadKey in hiddenKeys }
            }.getOrNull()

            val nextRem = pendingReminders.firstOrNull()
            val otpSender = latestOtpMsg?.let { msg ->
                msg.contactName?.takeIf { it.isNotBlank() }
                    ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
            }

            return WidgetDashboardSnapshot(
                latestOtpCode = latestOtpMsg?.extractedOtp?.trim()?.takeIf { it.isNotEmpty() },
                latestOtpMessageId = latestOtpMsg?.id,
                latestOtpThreadKey = latestOtpMsg?.threadKey,
                latestOtpSender = otpSender,
                latestOtpTimestampMillis = latestOtpMsg?.timestampMillis,
                nextReminderId = nextRem?.id,
                nextReminderSender = nextRem?.senderDisplay,
                nextReminderNote = nextRem?.noteText?.takeIf { it.isNotBlank() } ?: nextRem?.messageSnippet,
                nextReminderAtMillis = nextRem?.remindAtMillis,
                pendingReminderCount = pendingReminders.size,
                unreadPersonalCount = unreadPersonal,
                appLockEnabled = false,
                parcelsArrivingToday = parcelsToday,
                billsDueCount = billsDue
            )
        }

        suspend fun updateWidgetsNow(
            appContext: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            nowMillis: Long = System.currentTimeMillis()
        ) {
            val app = appContext as? TraiSmsApp ?: return
            val settings = runCatching { app.container.settingsStore.getSettingsSnapshot() }
                .getOrElse { AppSettings(appLockEnabled = true) }
            val snapshot = loadSnapshotFromDatabase(app.container.database, settings)
            val views = buildRemoteViews(appContext, snapshot, nowMillis)
            for (id in appWidgetIds) {
                appWidgetManager.updateAppWidget(id, views)
            }
        }

        fun buildRemoteViews(
            context: Context,
            snapshot: WidgetDashboardSnapshot,
            nowMillis: Long = System.currentTimeMillis()
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_traisms_home)

            val personalBadgeText = if (snapshot.unreadPersonalCount > 0) {
                "${snapshot.unreadPersonalCount} Personal unread"
            } else {
                "Personal • Caught up"
            }
            views.setTextViewText(R.id.widget_personal_badge, personalBadgeText)
            views.setTextViewText(
                R.id.widget_today_summary,
                formatWidgetTodayLine(snapshot.parcelsArrivingToday, snapshot.billsDueCount)
            )

            // Root click opens Messages
            views.setOnClickPendingIntent(
                R.id.widget_title,
                buildLaunchAppPendingIntent(context, WIDGET_DEST_MESSAGES, requestCode = WIDGET_PI_BASE + 1)
            )
            // Personal badge opens Personal tab
            views.setOnClickPendingIntent(
                R.id.widget_personal_badge,
                buildLaunchAppPendingIntent(context, WIDGET_DEST_PERSONAL, requestCode = WIDGET_PI_BASE + 2)
            )
            // Refresh button
            val refreshIntent = Intent(context, TraiSmsHomeWidgetProvider::class.java).apply {
                action = ACTION_WIDGET_REFRESH
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                WIDGET_PI_BASE + 3,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_btn, refreshPi)

            // OTP tile
            if (snapshot.appLockEnabled) {
                views.setTextViewText(R.id.widget_otp_code, "•••••• (App Lock)")
                views.setTextViewText(R.id.widget_otp_meta, "Unlock MySms to view or copy OTPs")
                views.setViewVisibility(R.id.widget_copy_otp_btn, View.GONE)
                views.setOnClickPendingIntent(
                    R.id.widget_otp_container,
                    buildLaunchAppPendingIntent(context, WIDGET_DEST_MESSAGES, requestCode = WIDGET_PI_BASE + 4)
                )
            } else if (!snapshot.latestOtpCode.isNullOrBlank()) {
                val otpCode = snapshot.latestOtpCode
                val timeLabel = snapshot.latestOtpTimestampMillis?.let { formatRelativeAge(it, nowMillis) }.orEmpty()
                val senderLabel = snapshot.latestOtpSender.orEmpty()
                val metaText = listOf(senderLabel, timeLabel).filter { it.isNotBlank() }.joinToString(" • ")
                    .ifBlank { "Latest verification code" }
                views.setTextViewText(R.id.widget_otp_code, "OTP $otpCode")
                views.setTextViewText(R.id.widget_otp_meta, metaText)
                views.setViewVisibility(R.id.widget_copy_otp_btn, View.VISIBLE)

                val copyIntent = Intent(context, TraiSmsHomeWidgetProvider::class.java).apply {
                    action = ACTION_WIDGET_COPY_OTP
                    putExtra(EXTRA_OTP_CODE, otpCode)
                    snapshot.latestOtpMessageId?.let { putExtra(EXTRA_OTP_MESSAGE_ID, it) }
                    snapshot.latestOtpThreadKey?.let { putExtra(EXTRA_OTP_THREAD_KEY, it) }
                }
                val copyPi = PendingIntent.getBroadcast(
                    context,
                    WIDGET_PI_BASE + 5,
                    copyIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_copy_otp_btn, copyPi)

                val openOtpIntent = Intent(context, MainActivity::class.java).apply {
                    action = ACTION_WIDGET_OPEN
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    snapshot.latestOtpThreadKey?.let { putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, it) }
                    snapshot.latestOtpMessageId?.let { putExtra(SmsNotificationHelper.EXTRA_FOCUS_MESSAGE_ID, it) }
                }
                val openOtpPi = PendingIntent.getActivity(
                    context,
                    WIDGET_PI_BASE + 6,
                    openOtpIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_otp_container, openOtpPi)
            } else {
                views.setTextViewText(R.id.widget_otp_code, "No recent OTP")
                views.setTextViewText(R.id.widget_otp_meta, "Incoming 2FA codes appear here offline")
                views.setViewVisibility(R.id.widget_copy_otp_btn, View.GONE)
                views.setOnClickPendingIntent(
                    R.id.widget_otp_container,
                    buildLaunchAppPendingIntent(context, WIDGET_DEST_MESSAGES, requestCode = WIDGET_PI_BASE + 4)
                )
            }

            // Reminder tile
            if (snapshot.appLockEnabled) {
                val countLabel = if (snapshot.pendingReminderCount > 0) {
                    "Reminders (${snapshot.pendingReminderCount})"
                } else {
                    "Reminders"
                }
                views.setTextViewText(R.id.widget_reminder_title, countLabel)
                views.setTextViewText(R.id.widget_reminder_body, "Unlock MySms to view reminder details")
            } else if (snapshot.nextReminderAtMillis != null) {
                val dueLabel = SmsReminderScheduler.formatCompactPillTime(snapshot.nextReminderAtMillis, nowMillis)
                val titleText = if (snapshot.pendingReminderCount > 1) {
                    "Next Reminder • $dueLabel (+${snapshot.pendingReminderCount - 1} more)"
                } else {
                    "Next Reminder • $dueLabel"
                }
                val bodyText = listOfNotNull(
                    snapshot.nextReminderSender?.takeIf { it.isNotBlank() },
                    snapshot.nextReminderNote?.takeIf { it.isNotBlank() }
                ).joinToString(": ").ifBlank { "SMS follow-up reminder" }
                views.setTextViewText(R.id.widget_reminder_title, titleText)
                views.setTextViewText(R.id.widget_reminder_body, bodyText)
            } else {
                views.setTextViewText(R.id.widget_reminder_title, "Reminders • None due")
                views.setTextViewText(R.id.widget_reminder_body, "Tap Remind under any SMS to schedule alerts")
            }

            views.setOnClickPendingIntent(
                R.id.widget_reminder_container,
                buildLaunchAppPendingIntent(context, WIDGET_DEST_REMINDERS, requestCode = WIDGET_PI_BASE + 7)
            )

            return views
        }

        private fun buildLaunchAppPendingIntent(
            context: Context,
            destination: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_WIDGET_OPEN
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_WIDGET_DESTINATION, destination)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        internal fun formatRelativeAge(timestampMillis: Long, nowMillis: Long): String {
            val deltaMs = (nowMillis - timestampMillis).coerceAtLeast(0L)
            val mins = deltaMs / 60_000L
            return when {
                mins < 1L -> "Just now"
                mins < 60L -> "${mins}m ago"
                mins < 24L * 60L -> "${mins / 60L}h ago"
                else -> SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(timestampMillis))
            }
        }
    }
}

/**
 * Lightweight trigger that refreshes pinned TRAISms Home-Screen Widgets and immediately exits
 * with zero overhead when the user has not pinned any widget.
 */
object TraiSmsWidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun requestUpdate(context: Context) {
        val appContext = context.applicationContext ?: context
        com.example.tile.QuickSettingsTileUpdater.requestCopyOtpTileUpdate(appContext)
        val mgr = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return
        val ids = runCatching {
            mgr.getAppWidgetIds(ComponentName(appContext, TraiSmsHomeWidgetProvider::class.java))
        }.getOrNull() ?: return
        if (ids.isEmpty()) return

        scope.launch {
            runCatching {
                TraiSmsHomeWidgetProvider.updateWidgetsNow(appContext, mgr, ids)
            }
        }
    }
}

private const val TODAY_LOOKBACK_MILLIS = 45L * 24L * 60L * 60L * 1000L
