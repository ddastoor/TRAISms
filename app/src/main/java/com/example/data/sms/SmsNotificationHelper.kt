package com.example.data.sms

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.db.SmsCategory
import com.example.domain.classifier.OtpDetector
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.ReplySuggestionEngine
import com.example.domain.classifier.SenderAddressType
import java.util.concurrent.atomic.AtomicInteger

/**
 * Category-aware SMS Notification dispatcher respecting Android 13+ POST_NOTIFICATIONS,
 * silent Promotional filtering, App Lock privacy redaction, and actionable shade buttons:
 * - OTP messages (when unlocked): 4 buttons via `DecoratedCustomViewStyle` (`Copy OTP`,
 *   `Archive`, `Assign Category`, `Delete`) overcoming SystemUI's 3-action limit.
 * - Non-OTP / App-Locked messages: 3 standard `NotificationCompat` actions (`Archive`,
 *   `Assign Category`, `Delete`).
 */
class SmsNotificationHelper(private val context: Context) {

    private val appContext = context.applicationContext

    init {
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return

        val channels = listOf(
            NotificationChannel(
                CHANNEL_PRIORITY,
                "Personal, OTP & Urgent Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority notifications for Personal contacts, OTP codes, Banking, and Civic alerts"
            },
            NotificationChannel(
                CHANNEL_STANDARD,
                "Service, Unknown & General SMS",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Standard notifications for deliveries, bookings, and unknown numbers"
            },
            NotificationChannel(
                CHANNEL_PROMO,
                "Promotional Offers (Silent)",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Low-priority silent notifications for marketing and TRAI -P messages"
                setSound(null, null)
                enableVibration(false)
            },
            NotificationChannel(
                CHANNEL_REMINDERS,
                "SMS Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority alerts for scheduled SMS follow-up reminders"
                enableVibration(true)
            },
            NotificationChannel(
                CHANNEL_DIGEST,
                "Daily Evening Digest",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Optional offline evening summary of spend, bills, parcels, and reminders"
            }
        )
        manager.createNotificationChannels(channels)
    }

    fun ensureVipNotificationChannel(threadKey: String, senderLabel: String): String {
        val channelId = vipChannelIdFor(threadKey)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return channelId
        runCatching {
            val manager = appContext.getSystemService(NotificationManager::class.java) ?: return channelId
            val cleanName = senderLabel.trim().ifBlank { threadKey }.take(40)
            val channel = NotificationChannel(
                channelId,
                "VIP • $cleanName",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Custom high-priority VIP alert channel for $cleanName (bypasses Quiet Hours)"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
        return channelId
    }

    fun deleteVipNotificationChannel(threadKey: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
            manager.deleteNotificationChannel(vipChannelIdFor(threadKey))
        }
    }

    fun postIncomingSmsNotification(
        messageId: Long = -1L,
        threadKey: String,
        rawAddress: String = threadKey,
        senderTitle: String,
        body: String,
        category: SmsCategory,
        extractedOtp: String?,
        redactPreviewForAppLock: Boolean,
        timestampMillis: Long = System.currentTimeMillis(),
        subscriptionId: Int = -1,
        isVip: Boolean = false,
        redactForLockedVault: Boolean = false,
        silentAlert: Boolean = false
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        runCatching {
            val channelId = when {
                isVip && !redactForLockedVault -> ensureVipNotificationChannel(threadKey, senderTitle)
                redactForLockedVault -> CHANNEL_STANDARD
                category == SmsCategory.PERSONAL ||
                    category == SmsCategory.OTP ||
                    category == SmsCategory.TRANSACTIONAL ||
                    category == SmsCategory.GOVERNMENT -> CHANNEL_PRIORITY
                category == SmsCategory.PROMOTIONAL -> CHANNEL_PROMO
                else -> CHANNEL_STANDARD
            }

            val notificationId = if (messageId > 0L) {
                notificationIdForMessage(messageId)
            } else {
                nextSyntheticNotificationId()
            }
            val groupKey = groupKeyForNotification(notificationId)
            val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val effectiveRedacted = redactPreviewForAppLock || redactForLockedVault
            val actionableOtp = extractedOtp?.trim()?.takeIf { it.isNotEmpty() && !redactPreviewForAppLock && !redactForLockedVault }

            // Slot 0: Content tap -> Open Locked Vault (if locked) or conversation thread in MainActivity
            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (redactForLockedVault) {
                    putExtra(EXTRA_OPEN_LOCKED_VAULT, true)
                } else {
                    putExtra(EXTRA_OPEN_THREAD_KEY, threadKey)
                    putExtra(EXTRA_MESSAGE_ID, messageId)
                }
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
            val openPendingIntent = PendingIntent.getActivity(
                appContext,
                requestCodeForSlot(notificationId, 0),
                openIntent,
                pendingIntentFlags
            )

            // Slot 1: Copy OTP -> Broadcast to SmsNotificationActionReceiver
            val copyOtpPendingIntent = actionableOtp?.let { otp ->
                val copyIntent = Intent(appContext, SmsNotificationActionReceiver::class.java).apply {
                    action = ACTION_COPY_OTP
                    putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(EXTRA_OTP_CODE, otp)
                    putExtra(EXTRA_THREAD_KEY, threadKey)
                    putExtra(EXTRA_MESSAGE_ID, messageId)
                }
                PendingIntent.getBroadcast(
                    appContext,
                    requestCodeForSlot(notificationId, 1),
                    copyIntent,
                    pendingIntentFlags
                )
            }

            // Slot 2: Archive -> Broadcast to SmsNotificationActionReceiver
            val archiveIntent = Intent(appContext, SmsNotificationActionReceiver::class.java).apply {
                action = ACTION_ARCHIVE
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_THREAD_KEY, threadKey)
                putExtra(EXTRA_MESSAGE_ID, messageId)
            }
            val archivePendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestCodeForSlot(notificationId, 2),
                archiveIntent,
                pendingIntentFlags
            )

            // Slot 3: Assign Category -> Direct Activity PendingIntent to MainActivity (Android 12+ trampoline compliant)
            val assignCategoryIntent = Intent(appContext, MainActivity::class.java).apply {
                action = ACTION_ASSIGN_CATEGORY
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_MESSAGE_ID, messageId)
                putExtra(EXTRA_THREAD_KEY, threadKey)
                putExtra(EXTRA_RAW_ADDRESS, rawAddress)
                putExtra(EXTRA_SENDER_TITLE, senderTitle)
                putExtra(EXTRA_CURRENT_CATEGORY, category.name)
            }
            val assignCategoryPendingIntent = PendingIntent.getActivity(
                appContext,
                requestCodeForSlot(notificationId, 3),
                assignCategoryIntent,
                pendingIntentFlags
            )

            // Slot 4: Delete -> Broadcast to SmsNotificationActionReceiver
            val deleteIntent = Intent(appContext, SmsNotificationActionReceiver::class.java).apply {
                action = ACTION_DELETE
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_MESSAGE_ID, messageId)
                putExtra(EXTRA_THREAD_KEY, threadKey)
            }
            val deletePendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestCodeForSlot(notificationId, 4),
                deleteIntent,
                pendingIntentFlags
            )

            // Slot 6: notification swiped away -> marks the message read when the user turned that on (receiver checks).
            val dismissedIntent = Intent(appContext, SmsNotificationActionReceiver::class.java).apply {
                action = ACTION_DISMISSED
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_MESSAGE_ID, messageId)
                putExtra(EXTRA_THREAD_KEY, threadKey)
            }
            val dismissedPendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestCodeForSlot(notificationId, SLOT_DISMISSED),
                dismissedIntent,
                pendingIntentFlags
            )

            // Slot 5: Inline Reply (Personal & full numeric phone threads when unlocked and non-OTP/non-RBM/non-group)
            val canInlineReply = isInlineReplyEligible(
                rawAddress = rawAddress,
                category = category,
                actionableOtp = actionableOtp,
                redactPreviewForAppLock = effectiveRedacted,
                threadKey = threadKey
            )
            val replyAction = if (canInlineReply) {
                val replyIntent = Intent(appContext, SmsNotificationActionReceiver::class.java).apply {
                    action = ACTION_INLINE_REPLY
                    setPackage(appContext.packageName)
                    putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(EXTRA_MESSAGE_ID, messageId)
                    putExtra(EXTRA_THREAD_KEY, threadKey)
                    putExtra(EXTRA_RAW_ADDRESS, rawAddress)
                    putExtra(EXTRA_SUBSCRIPTION_ID, subscriptionId)
                }
                val replyPendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val replyPendingIntent = PendingIntent.getBroadcast(
                    appContext,
                    requestCodeForSlot(notificationId, SLOT_INLINE_REPLY),
                    replyIntent,
                    replyPendingIntentFlags
                )
                // Our own reply suggestions as one-tap choices, so non-Pixel phones get them too (tapping still sends
                // through the user's reply action).
                val replyChoices = ReplySuggestionEngine.suggest(body).toTypedArray<CharSequence>()
                val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
                    .setLabel(appContext.getString(R.string.notif_action_reply))
                    .apply { if (replyChoices.isNotEmpty()) setChoices(replyChoices) }
                    .build()
                NotificationCompat.Action.Builder(
                    0,
                    appContext.getString(R.string.notif_action_reply),
                    replyPendingIntent
                )
                    .addRemoteInput(remoteInput)
                    .setAllowGeneratedReplies(false)
                    // Android Auto / Wear OS read these: a reply that needs no screen.
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setShowsUserInterface(false)
                    .build()
            } else {
                null
            }

            // Slot 7: "Mark as read" for Android Auto / Wear OS (invisible on the phone itself).
            val markReadIntent = Intent(appContext, SmsNotificationActionReceiver::class.java).apply {
                action = ACTION_MARK_READ
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_MESSAGE_ID, messageId)
                putExtra(EXTRA_THREAD_KEY, threadKey)
            }
            val markReadAction = NotificationCompat.Action.Builder(
                0,
                "Mark as read",
                PendingIntent.getBroadcast(
                    appContext,
                    requestCodeForSlot(notificationId, SLOT_MARK_READ),
                    markReadIntent,
                    pendingIntentFlags
                )
            )
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false)
                .build()

            val displayTitle = when {
                redactForLockedVault -> "New message"
                redactPreviewForAppLock -> "New ${category.title} SMS"
                actionableOtp != null -> "$senderTitle • OTP: $actionableOtp"
                isVip -> "VIP • $senderTitle"
                else -> "$senderTitle (${category.title})"
            }

            val displayBody = when {
                redactForLockedVault -> "Locked Vault message — unlock to view"
                redactPreviewForAppLock -> "Unlock MySms to view encrypted message"
                else -> body
            }

            val publicNotification = NotificationCompat.Builder(appContext, channelId)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(appContext.getString(R.string.app_name))
                .setContentText("New message received")
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setGroup(groupKey)
                .setGroupSummary(false)
                .setWhen(timestampMillis)
                .setShowWhen(true)
                .build()

            fun newBaseBuilder(): NotificationCompat.Builder =
                NotificationCompat.Builder(appContext, channelId)
                    .setSmallIcon(R.drawable.ic_stat_traisms)
                    .setContentTitle(displayTitle)
                    .setContentText(displayBody)
                    .setPriority(
                        if (channelId == CHANNEL_PRIORITY || isVip) NotificationCompat.PRIORITY_HIGH
                        else if (channelId == CHANNEL_PROMO) NotificationCompat.PRIORITY_LOW
                        else NotificationCompat.PRIORITY_DEFAULT
                    )
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setDeleteIntent(dismissedPendingIntent)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(publicNotification)
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .setGroup(groupKey)
                    .setGroupSummary(false)
                    .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
                    .setSilent(silentAlert)
                    .setWhen(timestampMillis)
                    .setShowWhen(true)
                    .addExtras(
                        Bundle().apply {
                            putString(EXTRA_THREAD_KEY, threadKey)
                            putLong(EXTRA_MESSAGE_ID, messageId)
                        }
                    )
                    .setContentIntent(openPendingIntent)
                    .apply {
                        // Android 7.x has no channels: sound/vibration come from the builder, otherwise every
                        // message notification arrived silently (and without heads-up).
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O && !silentAlert && channelId != CHANNEL_PROMO) {
                            setDefaults(NotificationCompat.DEFAULT_ALL)
                        }
                    }

            fun applyStandardActions(target: NotificationCompat.Builder): NotificationCompat.Builder =
                target
                    .setStyle(
                        NotificationCompat.BigTextStyle()
                            .setBigContentTitle(displayTitle)
                            .bigText(displayBody)
                    )
                    .addAction(
                        0,
                        appContext.getString(R.string.notif_action_archive),
                        archivePendingIntent
                    )
                    .addAction(
                        0,
                        appContext.getString(R.string.notif_action_assign_category),
                        assignCategoryPendingIntent
                    )
                    .addAction(
                        0,
                        appContext.getString(R.string.notif_action_delete),
                        deletePendingIntent
                    )

            val builder = if (redactForLockedVault) {
                newBaseBuilder()
            } else if (actionableOtp != null && copyOtpPendingIntent != null) {
                runCatching {
                    val collapsedViews = RemoteViews(
                        appContext.packageName,
                        R.layout.notification_sms_otp_collapsed
                    ).apply {
                        setTextViewText(R.id.notif_collapsed_title, displayTitle)
                        setTextViewText(R.id.notif_collapsed_body, displayBody)
                    }

                    fun buildExpandedOtpViews(maxBodyLines: Int): RemoteViews {
                        return RemoteViews(
                            appContext.packageName,
                            R.layout.notification_sms_otp_expanded
                        ).apply {
                            setTextViewText(R.id.notif_expanded_title, displayTitle)
                            setTextViewText(R.id.notif_expanded_body, displayBody)
                            setInt(R.id.notif_expanded_body, "setMaxLines", maxBodyLines)
                            setOnClickPendingIntent(R.id.notif_btn_copy_otp, copyOtpPendingIntent)
                            setOnClickPendingIntent(R.id.notif_btn_archive, archivePendingIntent)
                            setOnClickPendingIntent(R.id.notif_btn_assign_category, assignCategoryPendingIntent)
                            setOnClickPendingIntent(R.id.notif_btn_delete, deletePendingIntent)
                        }
                    }

                    val expandedViews = buildExpandedOtpViews(maxBodyLines = 6)
                    val headsUpViews = buildExpandedOtpViews(maxBodyLines = 2)

                    newBaseBuilder()
                        .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                        .setCustomContentView(collapsedViews)
                        .setCustomBigContentView(expandedViews)
                        .setCustomHeadsUpContentView(headsUpViews)
                }.getOrElse {
                    applyStandardActions(newBaseBuilder())
                }
            } else if (replyAction != null) {
                // A personal message you can reply to: conversation style (one message per notification, never
                // merged) so Android Auto can read it aloud and Wear OS shows it as a chat, plus mark-as-read.
                val sender = Person.Builder().setName(displayTitle).setKey(threadKey).build()
                val conversation = NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
                    .addMessage(displayBody, timestampMillis, sender)
                applyStandardActions(newBaseBuilder().addAction(replyAction))
                    .setStyle(conversation)
                    .addInvisibleAction(markReadAction)
            } else {
                applyStandardActions(newBaseBuilder())
            }

            // OTP countdown: Android 8+ shows the time left in the header and removes the notification when the code
            // expires, so stale codes don't pile up. Older versions keep the normal notification.
            val otpExpiresAt = actionableOtp?.let { OtpDetector.expiresAtMillis(body, timestampMillis) }
            if (otpExpiresAt != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val remaining = otpExpiresAt - System.currentTimeMillis()
                if (remaining > 0L) {
                    builder
                        .setTimeoutAfter(remaining)
                        .setWhen(otpExpiresAt)
                        .setShowWhen(true)
                        .setUsesChronometer(true)
                        .setChronometerCountDown(true)
                }
            }

            NotificationManagerCompat.from(appContext)
                .notify(notificationId, builder.build())
        }
    }

    fun cancelMessageNotification(messageId: Long, threadId: String) {
        Companion.cancelMessageNotification(appContext, messageId, threadId)
    }

    fun postSmsReminderNotification(
        reminderId: Long,
        messageId: Long,
        threadKey: String,
        senderDisplay: String,
        messageSnippet: String,
        noteText: String,
        remindAtMillis: Long,
        redactPreviewForAppLock: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        runCatching {
            val notificationId = reminderNotificationId(reminderId)
            val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_THREAD_KEY, threadKey)
                putExtra(EXTRA_FOCUS_MESSAGE_ID, messageId)
                putExtra(EXTRA_COMPLETE_REMINDER_ID, reminderId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
            val openPendingIntent = PendingIntent.getActivity(
                appContext,
                reminderRequestCodeForSlot(reminderId, 0),
                openIntent,
                pendingIntentFlags
            )

            val snoozeIntent = Intent(appContext, SmsReminderReceiver::class.java).apply {
                action = ACTION_REMINDER_SNOOZE
                setPackage(appContext.packageName)
                putExtra(EXTRA_REMINDER_ID, reminderId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
            val snoozePendingIntent = PendingIntent.getBroadcast(
                appContext,
                reminderRequestCodeForSlot(reminderId, 1),
                snoozeIntent,
                pendingIntentFlags
            )

            val doneIntent = Intent(appContext, SmsReminderReceiver::class.java).apply {
                action = ACTION_REMINDER_DONE
                setPackage(appContext.packageName)
                putExtra(EXTRA_REMINDER_ID, reminderId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
            val donePendingIntent = PendingIntent.getBroadcast(
                appContext,
                reminderRequestCodeForSlot(reminderId, 2),
                doneIntent,
                pendingIntentFlags
            )

            val title = if (redactPreviewForAppLock) {
                "SMS Reminder"
            } else {
                "Reminder: ${senderDisplay.ifBlank { threadKey }}"
            }

            val combinedBody = if (redactPreviewForAppLock) {
                "Unlock MySms to view your scheduled SMS reminder"
            } else {
                buildString {
                    val trimmedNote = noteText.trim()
                    val trimmedSnippet = messageSnippet.trim()
                    if (trimmedNote.isNotEmpty()) {
                        append(trimmedNote)
                        if (trimmedSnippet.isNotEmpty()) {
                            append("\nSMS: ")
                            append(trimmedSnippet)
                        }
                    } else if (trimmedSnippet.isNotEmpty()) {
                        append(trimmedSnippet)
                    } else {
                        append("Tap to open conversation")
                    }
                }
            }

            val publicNotification = NotificationCompat.Builder(appContext, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(appContext.getString(R.string.app_name))
                .setContentText("SMS Reminder")
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen(remindAtMillis)
                .setShowWhen(true)
                .build()

            val builder = NotificationCompat.Builder(appContext, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(title)
                .setContentText(combinedBody)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .setBigContentTitle(title)
                        .bigText(combinedBody)
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicNotification)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setOngoing(false)
                .setWhen(remindAtMillis)
                .setShowWhen(true)
                .setContentIntent(openPendingIntent)
                .addExtras(
                    Bundle().apply {
                        putString(EXTRA_THREAD_KEY, threadKey)
                        putLong(EXTRA_MESSAGE_ID, messageId)
                        putLong(EXTRA_REMINDER_ID, reminderId)
                    }
                )
                .addAction(
                    0,
                    appContext.getString(R.string.notif_action_open_thread),
                    openPendingIntent
                )
                .apply {
                    if (!redactPreviewForAppLock) {
                        addAction(
                            0,
                            appContext.getString(R.string.notif_action_snooze_15m),
                            snoozePendingIntent
                        )
                        addAction(
                            0,
                            appContext.getString(R.string.notif_action_done),
                            donePendingIntent
                        )
                    }
                }

            NotificationManagerCompat.from(appContext)
                .notify(notificationId, builder.build())
        }
    }

    fun postDailyDigestNotification(
        title: String,
        body: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        runCatching {
            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                appContext,
                NOTIFICATION_ID_DAILY_DIGEST,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val previewLine = body.lineSequence().firstOrNull().orEmpty()
            val publicDigestNotification = NotificationCompat.Builder(appContext, CHANNEL_DIGEST)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(appContext.getString(R.string.app_name))
                .setContentText("Daily SMS Digest ready")
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
            val notification = NotificationCompat.Builder(appContext, CHANNEL_DIGEST)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(title)
                .setContentText(previewLine)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicDigestNotification)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(openPendingIntent)
                .build()
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_DAILY_DIGEST, notification)
        }
    }

    /**
     * One-off notice after the update that removed scheduled sending (v1.0.79): lists the scheduled messages that were
     * cancelled instead of sent, so nothing the user was counting on disappears silently.
     */
    fun postScheduledSendingRemovedNotification(unsentPreviews: List<String>) {
        if (unsentPreviews.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        runCatching {
            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                appContext,
                NOTIFICATION_ID_SCHEDULED_SENDING_REMOVED,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val count = unsentPreviews.size
            val title = if (count == 1) "1 scheduled message was not sent" else "$count scheduled messages were not sent"
            val shown = unsentPreviews.take(5).joinToString("\n") { "• $it" }
            val more = if (count > 5) "\n…and ${count - 5} more" else ""
            val body = "MySms no longer sends messages at a set time, so these were cancelled. " +
                "Send them yourself if you still need to:\n$shown$more"
            val publicNotification = NotificationCompat.Builder(appContext, CHANNEL_STANDARD)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(appContext.getString(R.string.app_name))
                .setContentText(title)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
            val notification = NotificationCompat.Builder(appContext, CHANNEL_STANDARD)
                .setSmallIcon(R.drawable.ic_stat_traisms)
                .setContentTitle(title)
                .setContentText("MySms no longer sends messages at a set time.")
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicNotification)
                .setAutoCancel(true)
                .setContentIntent(openPendingIntent)
                .build()
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_SCHEDULED_SENDING_REMOVED, notification)
        }
    }

    companion object {
        const val CHANNEL_PRIORITY = "traisms_channel_priority"
        const val CHANNEL_STANDARD = "traisms_channel_standard"
        const val CHANNEL_PROMO = "traisms_channel_promo"
        const val CHANNEL_REMINDERS = "traisms_sms_reminders_v1"
        const val CHANNEL_DIGEST = "traisms_daily_digest_v1"
        // Outside the message range (1..268_435_455) and the reminder range (500_000_000+): 780_001 collided
        // with message #780_001's notification once a large history was imported.
        const val NOTIFICATION_ID_DAILY_DIGEST = 450_000_001
        const val NOTIFICATION_ID_SCHEDULED_SENDING_REMOVED = 450_000_002
        const val EXTRA_OPEN_THREAD_KEY = "extra_open_thread_key"
        const val EXTRA_OPEN_LOCKED_VAULT = "extra_open_locked_vault"
        const val EXTRA_FOCUS_MESSAGE_ID = "extra_focus_message_id"
        const val EXTRA_COMPLETE_REMINDER_ID = "extra_complete_reminder_id"

        /**
         * True when new messages won't alert the user: app notifications off (or POST_NOTIFICATIONS denied), or the
         * main message channel blocked. Some ColorOS / Funtouch versions block sideloaded apps' notifications by
         * default, so OTPs and bank alerts silently never showed.
         */
        fun areMessageNotificationsBlocked(context: Context): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = context.getSystemService(android.app.NotificationManager::class.java)
                    ?.getNotificationChannel(CHANNEL_PRIORITY)
                if (channel != null && channel.importance == android.app.NotificationManager.IMPORTANCE_NONE) return true
            }
            return false
        }

        /** MySms's notification settings (Android 8+), else its App info page. */
        fun openNotificationSettings(context: Context): Boolean {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.fromParts("package", context.packageName, null))
            }
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(intent); true }.getOrDefault(false)
        }

        fun vipChannelIdFor(threadKey: String): String {
            val sanitized = threadKey.replace(Regex("[^A-Za-z0-9_]"), "_").take(32).ifEmpty { "default" }
            val hash = (threadKey.hashCode().toLong() and 0x7FFF_FFFFL).toString(16)
            return "traisms_vip_${sanitized}_$hash"
        }

        const val ACTION_COPY_OTP = "com.traisms.app.action.NOTIF_COPY_OTP"
        const val ACTION_ARCHIVE = "com.traisms.app.action.NOTIF_ARCHIVE"
        const val ACTION_DELETE = "com.traisms.app.action.NOTIF_DELETE"
        const val ACTION_DISMISSED = "com.traisms.app.action.NOTIF_DISMISSED"
        const val ACTION_MARK_READ = "com.traisms.app.action.NOTIF_MARK_READ"
        const val ACTION_ASSIGN_CATEGORY = "com.traisms.app.action.NOTIF_ASSIGN_CATEGORY"
        const val ACTION_INLINE_REPLY = "com.example.action.NOTIFICATION_INLINE_REPLY"
        const val KEY_TEXT_REPLY = "key_text_reply"

        const val ACTION_REMINDER_TRIGGER = "com.traisms.app.action.SMS_REMINDER_TRIGGER"
        const val ACTION_REMINDER_SNOOZE = "com.traisms.app.action.SMS_REMINDER_SNOOZE"
        const val ACTION_REMINDER_DONE = "com.traisms.app.action.SMS_REMINDER_DONE"
        const val ACTION_THREAD_SNOOZE_WAKEUP = "com.traisms.app.action.THREAD_SNOOZE_WAKEUP"

        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_MESSAGE_ID = "extra_message_id"
        const val EXTRA_THREAD_KEY = "extra_thread_key"
        const val EXTRA_RAW_ADDRESS = "extra_raw_address"
        const val EXTRA_SENDER_TITLE = "extra_sender_title"
        const val EXTRA_CURRENT_CATEGORY = "extra_current_category"
        const val EXTRA_OTP_CODE = "extra_otp_code"
        const val EXTRA_SUBSCRIPTION_ID = "extra_subscription_id"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
        const val EXTRA_REMINDER_SNIPPET = "extra_reminder_snippet"
        const val EXTRA_REMINDER_NOTE = "extra_reminder_note"
        const val EXTRA_REMINDER_AT_MILLIS = "extra_reminder_at_millis"

        private const val SLOT_INLINE_REPLY = 5

        private const val SLOT_DISMISSED = 6
        private const val SLOT_MARK_READ = 7
        private const val REMINDER_NOTIF_BASE_ID = 500_000_000
        private const val REMINDER_NOTIF_SPAN = 100_000_000L

        const val GROUP_KEY_PREFIX = "traisms_msg_"
        private const val MESSAGE_NOTIF_ID_SPAN = 268_435_455L
        private val syntheticNotificationSeq = AtomicInteger(0)

        internal fun isInlineReplyEligible(
            rawAddress: String,
            category: SmsCategory,
            actionableOtp: String?,
            redactPreviewForAppLock: Boolean,
            threadKey: String = rawAddress
        ): Boolean {
            if (redactPreviewForAppLock || actionableOtp != null) return false
            if (PhoneAndSenderNormalizer.isRbmAgentAddress(rawAddress)) return false
            if (PhoneAndSenderNormalizer.isPlaceholderSender(rawAddress)) return false
            if (rawAddress.startsWith("GRP_") || threadKey.startsWith("GRP_")) return false
            val senderType = PhoneAndSenderNormalizer.classifySenderType(rawAddress)
            if (senderType == SenderAddressType.ALPHANUMERIC_HEADER) return false
            return category == SmsCategory.PERSONAL ||
                senderType == SenderAddressType.FULL_NUMERIC_PHONE
        }

        fun notificationIdForMessage(messageId: Long): Int =
            if (messageId > 0L) {
                ((messageId - 1L) % MESSAGE_NOTIF_ID_SPAN).toInt() + 1
            } else {
                nextSyntheticNotificationId()
            }

        private fun nextSyntheticNotificationId(): Int =
            -(syntheticNotificationSeq.updateAndGet { prev ->
                if (prev >= 268_435_455) 1 else prev + 1
            })

        fun groupKeyForNotification(notificationId: Int): String = "$GROUP_KEY_PREFIX$notificationId"

        fun requestCodeForSlot(notificationId: Int, slot: Int): Int = notificationId * 8 + slot

        fun notificationIdForThread(threadKey: String): Int = threadKey.hashCode()

        fun reminderNotificationId(reminderId: Long): Int =
            REMINDER_NOTIF_BASE_ID + ((reminderId.coerceAtLeast(1L) - 1L) % REMINDER_NOTIF_SPAN).toInt()

        fun reminderRequestCodeForSlot(reminderId: Long, slot: Int): Int {
            val base = ((reminderId.coerceAtLeast(1L) - 1L) % 20_000_000L).toInt()
            return 600_000_000 + base * 8 + slot
        }

        fun cancelSmsReminderNotification(context: Context, reminderId: Long) {
            if (reminderId <= 0L) return
            cancelNotification(context, reminderNotificationId(reminderId))
        }

        fun cancelNotification(context: Context, notificationId: Int) {
            runCatching {
                NotificationManagerCompat.from(context.applicationContext).cancel(notificationId)
            }
        }

        fun findActiveNotificationIdsForThread(context: Context, threadKey: String): List<Int> =
            runCatching {
                val manager = context.applicationContext.getSystemService(NotificationManager::class.java)
                    ?: return emptyList()
                manager.activeNotifications
                    .filter { sbn ->
                        val extras = sbn.notification?.extras
                        val isReminder = sbn.id >= REMINDER_NOTIF_BASE_ID ||
                            (extras?.getLong(EXTRA_REMINDER_ID, -1L) ?: -1L) > 0L
                        !isReminder && extras?.getString(EXTRA_THREAD_KEY) == threadKey
                    }
                    .map { it.id }
                    .distinct()
            }.getOrDefault(emptyList())

        fun findActiveNotificationIdsForMessage(context: Context, messageId: Long): List<Int> {
            if (messageId <= 0L) return emptyList()
            return runCatching {
                val manager = context.applicationContext.getSystemService(NotificationManager::class.java)
                    ?: return emptyList()
                manager.activeNotifications
                    .filter { sbn ->
                        val extras = sbn.notification?.extras
                        val isReminder = sbn.id >= REMINDER_NOTIF_BASE_ID ||
                            (extras?.getLong(EXTRA_REMINDER_ID, -1L) ?: -1L) > 0L
                        !isReminder && extras?.getLong(EXTRA_MESSAGE_ID, -1L) == messageId
                    }
                    .map { it.id }
                    .distinct()
            }.getOrDefault(emptyList())
        }

        fun cancelNotificationsForThread(
            context: Context,
            threadKey: String,
            messageIds: Collection<Long> = emptyList()
        ) {
            val ids = (
                listOf(notificationIdForThread(threadKey)) +
                    messageIds.filter { it > 0L }.map(::notificationIdForMessage) +
                    findActiveNotificationIdsForThread(context, threadKey)
                ).distinct()
            ids.forEach { cancelNotification(context, it) }
        }

        fun cancelMessageNotification(context: Context, messageId: Long, threadId: String) {
            val messageNotifIds = (
                (if (messageId > 0L) listOf(notificationIdForMessage(messageId)) else emptyList()) +
                    findActiveNotificationIdsForMessage(context, messageId)
                ).distinct()
            messageNotifIds.forEach { cancelNotification(context, it) }
            val summaryId = notificationIdForThread(threadId)
            val remainingForThread = findActiveNotificationIdsForThread(context, threadId)
                .filterNot { it == summaryId || it in messageNotifIds }
            if (remainingForThread.isEmpty()) {
                cancelNotification(context, summaryId)
            }
        }
    }
}
