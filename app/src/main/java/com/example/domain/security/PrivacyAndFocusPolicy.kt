package com.example.domain.security

import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import java.util.Calendar
import java.util.Locale

enum class IncomingNotificationDecision {
    SUPPRESS_BLOCKED,
    SUPPRESS_MUTED,
    SUPPRESS_QUIET_HOURS,
    POST_LOCKED_REDACTED,
    POST_VIP,
    POST_NORMAL
}

/**
 * 100% offline policy engine governing:
 * - Locked Vault notification redaction
 * - Blocked sender silent quarantine
 * - Scheduled & manual Quiet Hours with VIP / Government / optional OTP bypass
 * - TRAI 1909 7-day UCC spam reporting window eligibility (TCCCPR amendment, Feb 2025)
 */
object PrivacyAndFocusPolicy {

    // TRAI's 12 Feb 2025 TCCCPR amendment (complaint provisions in force from 13 Apr 2025) extended the UCC
    // complaint window from 3 days to 7 days.
    const val TRAI_1909_WINDOW_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L
    private const val TRAI_1909_WINDOW_HOURS: Int = 7 * 24

    /**
     * Returns true if [hourOfDay]:[minute] falls within `[startHour:startMinute, endHour:endMinute)`.
     * Supports both overnight windows (e.g., 22:00 -> 07:00) and same-day windows (e.g., 09:00 -> 18:00).
     */
    fun isWithinQuietHours(
        hourOfDay: Int,
        minute: Int,
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int
    ): Boolean {
        val currentMins = (hourOfDay.coerceIn(0, 23) * 60) + minute.coerceIn(0, 59)
        val startMins = (startHour.coerceIn(0, 23) * 60) + startMinute.coerceIn(0, 59)
        val endMins = (endHour.coerceIn(0, 23) * 60) + endMinute.coerceIn(0, 59)
        if (startMins == endMins) return false
        return if (startMins < endMins) {
            currentMins in startMins until endMins
        } else {
            currentMins >= startMins || currentMins < endMins
        }
    }

    fun isQuietModeActive(
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (settings.manualQuietModeEnabled) return true
        if (!settings.quietHoursEnabled) return false
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return isWithinQuietHours(
            hourOfDay = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE),
            startHour = settings.quietHoursStartHour,
            startMinute = settings.quietHoursStartMinute,
            endHour = settings.quietHoursEndHour,
            endMinute = settings.quietHoursEndMinute
        )
    }

    fun evaluateIncomingNotification(
        category: SmsCategory,
        extractedOtp: String?,
        isBlocked: Boolean,
        isLocked: Boolean,
        isMuted: Boolean,
        isVip: Boolean,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): IncomingNotificationDecision {
        if (isBlocked) return IncomingNotificationDecision.SUPPRESS_BLOCKED
        if (isMuted) return IncomingNotificationDecision.SUPPRESS_MUTED

        val quietActive = isQuietModeActive(settings, nowMillis)
        val isOtpMessage = category == SmsCategory.OTP || !extractedOtp.isNullOrBlank()
        val bypassesQuietHours = isVip ||
            category == SmsCategory.GOVERNMENT ||
            (settings.quietHoursAllowOtp && isOtpMessage)

        if (quietActive && !bypassesQuietHours) {
            return IncomingNotificationDecision.SUPPRESS_QUIET_HOURS
        }
        if (isLocked) {
            return IncomingNotificationDecision.POST_LOCKED_REDACTED
        }
        if (isVip) {
            return IncomingNotificationDecision.POST_VIP
        }
        return IncomingNotificationDecision.POST_NORMAL
    }

    /**
     * TRAI accepts UCC spam SMS complaints within 7 days of receiving the SMS.
     */
    fun isEligibleForTrai1909(
        messageTimestampMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (messageTimestampMillis <= 0L) return false
        val ageMillis = nowMillis - messageTimestampMillis
        return ageMillis in 0L..TRAI_1909_WINDOW_MILLIS
    }

    fun remainingTraiWindowHours(
        messageTimestampMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        if (!isEligibleForTrai1909(messageTimestampMillis, nowMillis)) return 0
        val remainingMillis = (TRAI_1909_WINDOW_MILLIS - (nowMillis - messageTimestampMillis)).coerceAtLeast(0L)
        return ((remainingMillis + 3_599_999L) / 3_600_000L).toInt().coerceIn(1, TRAI_1909_WINDOW_HOURS)
    }

    fun formatClockTime(hour: Int, minute: Int): String {
        val safeHour = hour.coerceIn(0, 23)
        val safeMin = minute.coerceIn(0, 59)
        val period = if (safeHour < 12) "AM" else "PM"
        val displayHour = when {
            safeHour == 0 -> 12
            safeHour > 12 -> safeHour - 12
            else -> safeHour
        }
        return if (safeMin == 0) {
            "$displayHour:00 $period"
        } else {
            String.format(Locale.US, "%d:%02d %s", displayHour, safeMin, period)
        }
    }

    fun formatQuietWindowLabel(
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int
    ): String = "${formatClockTime(startHour, startMinute)} – ${formatClockTime(endHour, endMinute)}"

    data class QuietWindowPreset(
        val id: String,
        val label: String,
        val startHour: Int,
        val startMinute: Int,
        val endHour: Int,
        val endMinute: Int
    )

    val QUIET_WINDOW_PRESETS: List<QuietWindowPreset> = listOf(
        QuietWindowPreset("night_22_07", "10 PM – 7 AM", 22, 0, 7, 0),
        QuietWindowPreset("night_23_07", "11 PM – 7 AM", 23, 0, 7, 0),
        QuietWindowPreset("night_21_08", "9 PM – 8 AM", 21, 0, 8, 0),
        QuietWindowPreset("work_09_18", "Work 9 AM – 6 PM", 9, 0, 18, 0)
    )
}
