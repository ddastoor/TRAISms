package com.example.data.db

import kotlinx.serialization.Serializable

/**
 * Exhaustive 8-tab SMS categorization taxonomy for TRAISms:
 * Personal, Transactional, Service, OTP, Promotional, Government, Unknown, Other.
 */
@Serializable
enum class SmsCategory(
    val title: String,
    val shortBadge: String,
    val subtitle: String
) {
    PERSONAL(
        title = "Personal",
        shortBadge = "Personal",
        subtitle = "Saved contacts & personal rules"
    ),
    TRANSACTIONAL(
        title = "Txn",
        shortBadge = "Txn • -T",
        subtitle = "Banking, UPI, cards, billing & TRAI -T"
    ),
    SERVICE(
        title = "Svc",
        shortBadge = "Svc • -S",
        subtitle = "Telecom, shipping, bookings & TRAI -S"
    ),
    OTP(
        title = "OTP",
        shortBadge = "OTP • 2FA",
        subtitle = "Verification codes & login PINs"
    ),
    PROMOTIONAL(
        title = "Promo",
        shortBadge = "Promo • -P",
        subtitle = "Offers, marketing & TRAI -P"
    ),
    GOVERNMENT(
        title = "Govt",
        shortBadge = "Govt • -G",
        subtitle = "Civic notices, alerts & TRAI -G"
    ),
    UNKNOWN(
        title = "Unknown",
        shortBadge = "Unknown",
        subtitle = "Unsaved raw mobile numbers"
    ),
    OTHER(
        title = "Othr",
        shortBadge = "Othr",
        subtitle = "Uncategorized messages"
    );

    companion object {
        val orderedTabs: List<SmsCategory> = entries.toList()
    }
}
