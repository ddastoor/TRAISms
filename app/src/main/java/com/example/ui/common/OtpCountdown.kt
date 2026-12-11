package com.example.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay

/** How long "Expired" stays on an OTP chip after the code stops working; older codes show nothing. */
private const val EXPIRED_LABEL_WINDOW_MS = 60L * 60L * 1000L

/** Milliseconds left on a code, 0 for "just expired" (within the last hour), null when there is nothing to show. */
internal fun otpRemainingMillis(expiresAtMillis: Long?, nowMillis: Long): Long? {
    if (expiresAtMillis == null) return null
    val remaining = expiresAtMillis - nowMillis
    return when {
        remaining > 0L -> remaining
        -remaining <= EXPIRED_LABEL_WINDOW_MS -> 0L
        else -> null
    }
}

/**
 * Ticks once a second until the code expires, then stops. Time advances by the larger of the wall clock and the
 * ticks counted, so the loop always ends: in real time on a phone, and quickly in tests (whose virtual clock runs
 * delay() without moving the wall clock).
 */
@Composable
fun rememberOtpRemainingMillis(expiresAtMillis: Long?): Long? {
    val remaining by produceState(
        initialValue = otpRemainingMillis(expiresAtMillis, System.currentTimeMillis()),
        expiresAtMillis
    ) {
        val startedAt = System.currentTimeMillis()
        var ticks = 0L
        while (true) {
            val now = maxOf(System.currentTimeMillis(), startedAt + ticks * 1_000L)
            val left = otpRemainingMillis(expiresAtMillis, now)
            value = left
            if (left == null || left <= 0L) break
            delay(1_000L)
            ticks++
        }
    }
    return remaining
}

/** "4:32 left" while the code works, "Expired" shortly after. */
@Composable
fun OtpCountdownLabel(
    remainingMillis: Long,
    color: Color,
    modifier: Modifier = Modifier
) {
    val totalSeconds = (remainingMillis + 999L) / 1_000L
    val text = if (remainingMillis <= 0L) {
        "Expired"
    } else {
        "%d:%02d left".format(totalSeconds / 60L, totalSeconds % 60L)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
        maxLines = 1,
        modifier = modifier.testTag("otp_countdown_label")
    )
}
