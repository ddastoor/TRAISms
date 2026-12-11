package com.example.data.sms

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.finance.BudgetCategory
import com.example.domain.finance.BudgetEngine
import com.example.domain.finance.MoneyAndBillAnalyticsEngine

/** Monthly-budget alerts at 80% and 100% (local notification; nothing leaves the phone). */
object BudgetAlertNotifier {

    const val CHANNEL_BUDGETS = "traisms_budgets_v1"
    private const val NOTIFICATION_ID_BASE = 480_000_000

    fun post(context: Context, category: BudgetCategory, spent: Double, limit: Double, percentReached: Int) {
        val spentText = MoneyAndBillAnalyticsEngine.formatMoney(spent, "INR", "₹")
        val limitText = MoneyAndBillAnalyticsEngine.formatMoney(limit, "INR", "₹")
        val title = if (percentReached >= BudgetEngine.ALERT_FULL_PERCENT) {
            "${category.label} budget used up"
        } else {
            "${category.label} budget ${BudgetEngine.ALERT_AT_PERCENT}% used"
        }
        val text = "$spentText of $limitText spent this month"
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_BASE + category.ordinal,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_BUDGETS)
            .setSmallIcon(R.drawable.ic_stat_traisms)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (manager.areNotificationsEnabled()) {
                @Suppress("MissingPermission")
                manager.notify(NOTIFICATION_ID_BASE + category.ordinal, notification)
            }
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_BUDGETS) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_BUDGETS, "Monthly budgets", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Alerts when a monthly budget reaches 80% and 100%"
            }
        )
    }
}
