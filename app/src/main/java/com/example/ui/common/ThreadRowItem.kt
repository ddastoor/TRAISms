package com.example.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.ThreadSummary
import com.example.data.sms.ReplyQuoteFormatter
import com.example.domain.classifier.OtpDetector
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderDirectory
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.security.ScamShieldDetector
import com.example.ui.theme.CategoryOtpBg
import com.example.ui.theme.CategoryOtpFg
import com.example.ui.theme.DarkCategoryOtpBg
import com.example.ui.theme.DarkCategoryOtpFg
import com.example.ui.theme.EmeraldTertiary
import com.example.ui.theme.EmeraldTertiaryContainer
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.LocalSmsTextPreferences
import com.example.ui.theme.smsSnippetBodyStyle

private data class SwipeActionVisualSpec(
    val bgColor: Color,
    val label: String,
    val icon: ImageVector,
    val tint: Color
)

@Composable
private fun resolveSwipeActionVisualSpec(
    action: LeftSwipeAction,
    isArchiveScreen: Boolean,
    hasUnread: Boolean = false
): SwipeActionVisualSpec = when (action) {
    LeftSwipeAction.ARCHIVE -> if (isArchiveScreen) {
        SwipeActionVisualSpec(
            bgColor = MaterialTheme.colorScheme.tertiaryContainer,
            label = "Unarchive",
            icon = Icons.Outlined.Unarchive,
            tint = MaterialTheme.colorScheme.tertiary
        )
    } else {
        SwipeActionVisualSpec(
            bgColor = MaterialTheme.colorScheme.primaryContainer,
            label = "Archive",
            icon = Icons.Outlined.Archive,
            tint = MaterialTheme.colorScheme.primary
        )
    }
    LeftSwipeAction.DELETE -> SwipeActionVisualSpec(
        bgColor = MaterialTheme.colorScheme.errorContainer,
        label = "Delete",
        icon = Icons.Outlined.DeleteOutline,
        tint = MaterialTheme.colorScheme.error
    )
    LeftSwipeAction.ASSIGN_CATEGORY -> SwipeActionVisualSpec(
        bgColor = MaterialTheme.colorScheme.secondaryContainer,
        label = "Assign Category",
        icon = Icons.Outlined.DriveFileMove,
        tint = MaterialTheme.colorScheme.onSecondaryContainer
    )
    LeftSwipeAction.MARK_UNREAD -> if (hasUnread) {
        SwipeActionVisualSpec(
            bgColor = MaterialTheme.colorScheme.tertiaryContainer,
            label = "Mark Read",
            icon = Icons.Outlined.MarkEmailRead,
            tint = MaterialTheme.colorScheme.onTertiaryContainer
        )
    } else {
        SwipeActionVisualSpec(
            bgColor = MaterialTheme.colorScheme.primaryContainer,
            label = "Mark Unread",
            icon = Icons.Outlined.MarkEmailUnread,
            tint = MaterialTheme.colorScheme.primary
        )
    }
    LeftSwipeAction.SNOOZE -> SwipeActionVisualSpec(
        bgColor = MaterialTheme.colorScheme.tertiaryContainer,
        label = "Snooze",
        icon = Icons.Outlined.Snooze,
        tint = MaterialTheme.colorScheme.onTertiaryContainer
    )
    LeftSwipeAction.CALL -> SwipeActionVisualSpec(
        bgColor = MaterialTheme.colorScheme.tertiaryContainer,
        label = "Call",
        icon = Icons.Outlined.Call,
        tint = MaterialTheme.colorScheme.onTertiaryContainer
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ThreadRowItem(
    thread: ThreadSummary,
    isArchiveScreen: Boolean,
    leftSwipeAction: LeftSwipeAction,
    rightSwipeAction: LeftSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
    showCategoryPill: Boolean,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onAvatarClick: (() -> Unit)? = null,
    onCopyOtp: (String) -> Unit,
    onSwipeLeftAction: (ThreadSummary) -> Unit,
    onSwipeRightAssignCategory: (ThreadSummary) -> Unit = {},
    onSwipeRightAction: ((ThreadSummary) -> Unit)? = null,
    onSmartActionFeedback: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val smsTextPrefs = LocalSmsTextPreferences.current
    val currentThread by rememberUpdatedState(thread)
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeftAction)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRightAction)
    val currentOnSwipeRightLegacy by rememberUpdatedState(onSwipeRightAssignCategory)

    val dismissState = rememberSwipeToDismissBoxState(
        positionalThreshold = { totalDistance -> totalDistance * 0.35f },
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.EndToStart -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnSwipeLeft(currentThread)
                    false // Snap cleanly while list updates via reactive Room Flow
                }
                SwipeToDismissBoxValue.StartToEnd -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val rightHandler = currentOnSwipeRight
                    if (rightHandler != null) {
                        rightHandler(currentThread)
                    } else {
                        currentOnSwipeRightLegacy(currentThread)
                    }
                    false // Snap back cleanly after executing configured right-swipe action
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    val cardShape = RoundedCornerShape(16.dp)
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = !thread.isLockedInInbox,
        enableDismissFromEndToStart = !thread.isLockedInInbox,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(cardShape)
            .testTag("thread_row_${thread.threadKey}"),
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val isStartToEnd = direction == SwipeToDismissBoxValue.StartToEnd
            val isEndToStart = direction == SwipeToDismissBoxValue.EndToStart

            val activeSpec = when {
                isStartToEnd -> resolveSwipeActionVisualSpec(
                    action = rightSwipeAction,
                    isArchiveScreen = isArchiveScreen,
                    hasUnread = thread.unreadCount > 0
                )
                isEndToStart -> resolveSwipeActionVisualSpec(
                    action = leftSwipeAction,
                    isArchiveScreen = isArchiveScreen,
                    hasUnread = thread.unreadCount > 0
                )
                else -> null
            }
            val bgColor = activeSpec?.bgColor ?: MaterialTheme.colorScheme.surfaceContainerLow

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = 20.dp)
            ) {
                if (isStartToEnd && activeSpec != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.align(Alignment.CenterStart)
                    ) {
                        Icon(
                            imageVector = activeSpec.icon,
                            contentDescription = activeSpec.label,
                            tint = activeSpec.tint
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = activeSpec.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = activeSpec.tint
                        )
                    }
                } else if (isEndToStart && activeSpec != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    ) {
                        Text(
                            text = activeSpec.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = activeSpec.tint
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = activeSpec.icon,
                            contentDescription = activeSpec.label,
                            tint = activeSpec.tint
                        )
                    }
                }
            }
        },
        content = {
            val hasUnread = thread.unreadCount > 0
            val isRbmSender = PhoneAndSenderNormalizer.isRbmAgentAddress(thread.rawAddress)
            val customNickname = thread.customNickname?.trim()?.takeIf { it.isNotEmpty() }
            // Known DLT headers read as the business ("VM-HDFCBK-T" -> "HDFC Bank"); the header itself stays visible below.
            val directoryName = remember(thread.rawAddress, thread.contactName) {
                if (thread.contactName == null) SenderDirectory.readableName(thread.rawAddress) else null
            }
            val baseSenderDisplay = thread.contactName
                ?: directoryName
                ?: PhoneAndSenderNormalizer.formatDisplaySender(thread.rawAddress)
            val senderDisplay = customNickname ?: baseSenderDisplay
            val style = thread.category.visualStyle(isDark)
            val scamAssessment = remember(thread.rawAddress, thread.latestBody, thread.contactName, thread.category) {
                ScamShieldDetector.assess(
                    rawAddress = thread.rawAddress,
                    body = thread.latestBody,
                    isSavedContact = thread.contactName != null,
                    category = thread.category
                )
            }
            val smartRowChips = remember(thread.rawAddress, thread.latestBody, thread.category, thread.latestTimestampMillis, scamAssessment.isSuspicious) {
                SmartEntityExtractor.extract(
                    rawAddress = thread.rawAddress,
                    body = thread.latestBody,
                    category = thread.category,
                    messageTimestampMillis = thread.latestTimestampMillis,
                    isSuspiciousScam = scamAssessment.isSuspicious,
                    allowGatedExternalChipsOnScam = true
                ).take(2)
            }
            var pendingScamGateChip by remember { mutableStateOf<SmartActionChip?>(null) }
            val otpBg = if (isDark) DarkCategoryOtpBg else CategoryOtpBg
            val otpFg = if (isDark) DarkCategoryOtpFg else CategoryOtpFg

            val rowContainerColor = when {
                isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
                hasUnread && !isDark -> MaterialTheme.colorScheme.surface
                hasUnread && isDark -> MaterialTheme.colorScheme.surfaceContainer
                else -> MaterialTheme.colorScheme.surface
            }
            val rowBorderColor = when {
                isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                hasUnread -> MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.38f else 0.24f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.42f else 0.5f)
            }
            // Flat tonal card: a hairline outline, no shadow (cheaper to draw while scrolling).
            Surface(
                color = rowContainerColor,
                shape = cardShape,
                border = BorderStroke(if (isSelected || hasUnread) 1.2.dp else 1.dp, rowBorderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    // Sender avatar: flat tonal disc in the category colour
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else style.containerColor
                            )
                            .then(
                                if (onAvatarClick != null) {
                                    Modifier.clickable(onClick = onAvatarClick)
                                } else {
                                    Modifier
                                }
                            )
                            .testTag("thread_avatar_${thread.threadKey}")
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Text(
                                text = buildSenderAvatarLabel(senderDisplay),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = style.contentColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(13.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = senderDisplay,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isRbmSender) {
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Icon(
                                        imageVector = Icons.Filled.Verified,
                                        contentDescription = "Verified RCS business",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .size(15.dp)
                                            .testTag("thread_rbm_verified_badge_${thread.threadKey}")
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            if (thread.isLockedInInbox) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = "Locked conversation",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .testTag("locked_indicator_${thread.threadKey}")
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            if (thread.isPinned) {
                                Icon(
                                    imageVector = Icons.Filled.PushPin,
                                    contentDescription = "Pinned conversation",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .testTag("pinned_indicator_${thread.threadKey}")
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text(
                                text = formatSmsTimestamp(thread.latestTimestampMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasUnread) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        if (customNickname != null) {
                            val subtitleText = if (thread.contactName != null && thread.contactName != thread.rawAddress) {
                                "${thread.contactName} • ${thread.rawAddress}"
                            } else {
                                thread.rawAddress
                            }
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("thread_nickname_subtitle_${thread.threadKey}")
                            )
                        } else if (thread.contactName != null || directoryName != null) {
                            Text(
                                text = thread.rawAddress,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(3.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val displayLatestBody = remember(thread.latestBody, thread.isLockedInInbox) {
                                if (thread.isLockedInInbox) {
                                    "Locked conversation"
                                } else {
                                    ReplyQuoteFormatter.extractDisplayBody(thread.latestBody)
                                }
                            }
                            Text(
                                text = displayLatestBody,
                                style = smsSnippetBodyStyle(
                                    MaterialTheme.typography.bodyMedium,
                                    smsTextPrefs.fontSize,
                                    smsTextPrefs.bold,
                                    hasUnread && !thread.isLockedInInbox
                                ),
                                color = if (thread.isLockedInInbox) MaterialTheme.colorScheme.primary
                                else if (hasUnread) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (thread.isLockedInInbox) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("thread_row_body_${thread.threadKey}")
                            )

                            if (hasUnread) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondary)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = thread.unreadCount.coerceAtMost(99).toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        // Quick Copy OTP chip, transport badge, attachment icon, scam warning, muted badge, smart chips & optional category tag
                        val showChipsRow = if (thread.isLockedInInbox) {
                            showCategoryPill || thread.isMuted
                        } else {
                            thread.extractedOtp != null ||
                                showCategoryPill ||
                                thread.transportType != "SMS" ||
                                thread.hasAttachments ||
                                thread.isMuted ||
                                scamAssessment.isSuspicious ||
                                smartRowChips.isNotEmpty()
                        }
                        if (showChipsRow) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (showCategoryPill) {
                                    CategoryBadgePill(
                                        category = thread.category,
                                        modifier = Modifier.align(Alignment.CenterVertically)
                                    )
                                }
                                if (thread.isMuted) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .testTag("thread_muted_badge_${thread.threadKey}")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.NotificationsOff,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text(
                                                text = "Muted",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                                if (!thread.isLockedInInbox) {
                                if (scamAssessment.isSuspicious) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.error,
                                        shape = RoundedCornerShape(6.dp),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .testTag("scam_warning_badge_${thread.threadKey}")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.WarningAmber,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Scam Warning",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                                if (thread.transportType != "SMS") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .testTag("thread_transport_badge_${thread.threadKey}")
                                    ) {
                                        Text(
                                            text = thread.transportType,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (thread.hasAttachments) {
                                    Icon(
                                        imageVector = Icons.Outlined.AttachFile,
                                        contentDescription = "Has attachments",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .size(16.dp)
                                            .testTag("thread_attachment_icon_${thread.threadKey}")
                                    )
                                }
                                thread.extractedOtp?.let { otpCode ->
                                    val otpExpiresAt = remember(thread.latestMessageId, thread.latestBody) {
                                        OtpDetector.expiresAtMillis(thread.latestBody, thread.latestTimestampMillis)
                                    }
                                    val otpRemaining = rememberOtpRemainingMillis(otpExpiresAt)
                                    Surface(
                                        onClick = { onCopyOtp(otpCode) },
                                        color = otpBg,
                                        contentColor = otpFg,
                                        shape = RoundedCornerShape(8.dp),
                                        // Border on the Surface itself: a .border() modifier wrapped the 48dp touch
                                        // box and drew a second, larger outline around the pill.
                                        border = androidx.compose.foundation.BorderStroke(1.dp, otpFg.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .testTag("copy_otp_chip_${thread.threadKey}")
                                            .defaultMinSize(minHeight = 32.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.ContentCopy,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Text(
                                                text = stringResource(R.string.copy_otp_chip, otpCode),
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontFamily = JetBrainsMonoFamily,
                                                    fontWeight = FontWeight.Bold
                                                ),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            if (otpRemaining != null) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                OtpCountdownLabel(
                                                    remainingMillis = otpRemaining,
                                                    color = otpFg.copy(alpha = 0.8f)
                                                )
                                            }
                                        }
                                    }
                                }
                                smartRowChips.forEachIndexed { idx, chip ->
                                    SmartActionChipPill(
                                        label = chip.label,
                                        isCalendar = chip.eventStartMillis != null,
                                        iconOverride = smartChipIconOverride(chip.kind),
                                        onClick = {
                                            if (chip.requiresScamConfirmation && chip.actionUri != null) {
                                                pendingScamGateChip = chip
                                            } else {
                                                executeSmartActionChip(context, chip)?.let { msg ->
                                                    onSmartActionFeedback?.invoke(msg)
                                                }
                                            }
                                        },
                                        modifier = Modifier.testTag("smart_row_chip_${thread.threadKey}_$idx")
                                    )
                                }
                                }
                            }
                        }
                    }
                }
            }
            pendingScamGateChip?.let { gatedChip ->
                ScamLinkConfirmDialog(
                    url = gatedChip.actionUri.orEmpty(),
                    onDismiss = { pendingScamGateChip = null },
                    onProceed = { _ ->
                        pendingScamGateChip = null
                        executeSmartActionChip(context, gatedChip)?.let { msg ->
                            onSmartActionFeedback?.invoke(msg)
                        }
                    }
                )
            }
        }
    )
}

/**
 * "Call" swipe action: opens the dialer with the conversation's number for a person (the user still taps Call; no
 * CALL_PHONE permission). Business headers, short codes and groups cannot be called, so the user gets a message.
 */
fun swipeToCall(context: android.content.Context, thread: ThreadSummary, onMessage: (String) -> Unit) {
    val isPhone = !thread.threadKey.startsWith("GRP_") &&
        com.example.data.sms.AppIntegrationHelper.isNumericPhoneAddress(thread.rawAddress, thread.threadKey)
    if (!isPhone) {
        onMessage("Only phone numbers can be called")
        return
    }
    if (!com.example.data.sms.AppIntegrationHelper.launchDialer(context, thread.rawAddress)) {
        onMessage("No phone app found to make the call")
    }
}
