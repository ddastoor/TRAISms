package com.example.data.sms

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.travel.ParcelRadarItem
import com.example.domain.travel.ParcelRadarStatus
import com.example.domain.travel.TripOrTicketItem
import com.example.domain.travel.TripOrTicketKind
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.worker.TravelDayCardWorker
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Delivery-day and travel-day cards: one quiet notification that keeps what you need at the door or the station in
 * the shade (delivery OTP, agent number, tracking ID; PNR, seat, departure). Built only from the user's own SMS on the
 * phone; it never sends anything and needs no extra permission.
 *
 * - An "out for delivery" SMS posts the delivery card at once; a "delivered" SMS from the same sender removes it; it
 *   also expires at midnight.
 * - A train / flight / event SMS schedules the travel card for 6 AM on the day (or 3 hours before departure, whichever
 *   is earlier); it expires 2 hours after departure.
 */
object DayCardNotifier {

    const val CHANNEL_DAY_CARDS = "traisms_day_cards_v1"
    private const val DELIVERY_ID_BASE = 460_000_000
    private const val TRAVEL_ID_BASE = 470_000_000
    private const val ID_SPAN = 1_000_000
    private const val HOUR_MILLIS = 60L * 60L * 1000L
    private const val TRAVEL_CARD_LEAD_MILLIS = 3 * HOUR_MILLIS
    private const val TRAVEL_CARD_MORNING_HOUR = 6
    private const val TRAVEL_CARD_AFTER_DEPARTURE_MILLIS = 2 * HOUR_MILLIS

    fun deliveryNotificationId(threadKey: String): Int =
        DELIVERY_ID_BASE + Math.floorMod(threadKey.hashCode(), ID_SPAN)

    fun travelNotificationId(messageId: Long): Int =
        TRAVEL_ID_BASE + Math.floorMod(messageId.hashCode(), ID_SPAN)

    /** Called once for each newly received SMS (not for blocked or vault-locked senders). */
    fun onIncomingMessage(
        context: Context,
        message: SmsMessageEntity,
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (message.category == SmsCategory.PROMOTIONAL || message.id <= 0L) return
        val snapshot = TripsAndParcelsEngine.analyze(listOf(message), emptyMap(), nowMillis = nowMillis)
        snapshot.parcels.forEach { parcel ->
            when (parcel.status) {
                ParcelRadarStatus.OUT_FOR_DELIVERY -> if (settings.deliveryDayCardEnabled) {
                    postDeliveryCard(context, parcel, settings.appLockEnabled, nowMillis)
                }
                ParcelRadarStatus.DELIVERED, ParcelRadarStatus.LIKELY_DELIVERED ->
                    cancel(context, deliveryNotificationId(parcel.threadKey))
                ParcelRadarStatus.IN_TRANSIT -> Unit
            }
        }
        if (settings.travelDayCardEnabled) {
            snapshot.tripsAndTickets
                .filter { it.isTravelCardCandidate(nowMillis) }
                .forEach { scheduleTravelCard(context, it, nowMillis) }
        }
    }

    private fun TripOrTicketItem.isTravelCardCandidate(nowMillis: Long): Boolean {
        val start = eventStartMillis ?: return false
        val travelKind = kind == TripOrTicketKind.TRAIN || kind == TripOrTicketKind.FLIGHT ||
            kind == TripOrTicketKind.EVENT_TICKET
        return travelKind && start > nowMillis
    }

    /** When the travel card should appear: 6 AM on the day, or 3 hours before departure if that is earlier. */
    fun travelCardShowAtMillis(departureMillis: Long, nowMillis: Long): Long {
        val morning = Calendar.getInstance().apply {
            timeInMillis = departureMillis
            set(Calendar.HOUR_OF_DAY, TRAVEL_CARD_MORNING_HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return minOf(morning, departureMillis - TRAVEL_CARD_LEAD_MILLIS).coerceAtLeast(nowMillis)
    }

    private fun scheduleTravelCard(context: Context, trip: TripOrTicketItem, nowMillis: Long) {
        val departure = trip.eventStartMillis ?: return
        val delay = (travelCardShowAtMillis(departure, nowMillis) - nowMillis).coerceAtLeast(0L)
        val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        val request = OneTimeWorkRequestBuilder<TravelDayCardWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(TravelDayCardWorker.KEY_MESSAGE_ID to trip.messageId))
            .build()
        workManager.enqueueUniqueWork(
            TravelDayCardWorker.uniqueWorkName(trip.messageId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    private fun postDeliveryCard(
        context: Context,
        parcel: ParcelRadarItem,
        redactForAppLock: Boolean,
        nowMillis: Long
    ) {
        val lines = buildList {
            if (!redactForAppLock) parcel.deliveryOtp?.let { add("Delivery OTP: $it") }
            parcel.agentPhone?.let { add("Delivery agent: $it") }
            parcel.awbCode?.let { add("Tracking ID: $it") }
        }
        val summary = lines.firstOrNull() ?: "Out for delivery today"
        val endOfDay = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val notificationId = deliveryNotificationId(parcel.threadKey)
        val builder = baseBuilder(context, "Delivery today • ${parcel.courierTitle}", summary, lines, endOfDay - nowMillis)
            .setContentIntent(openThreadIntent(context, parcel.threadKey, parcel.messageId, notificationId))
        parcel.agentPhone?.let { phone ->
            dialIntent(context, phone, notificationId)?.let { builder.addAction(0, "Call agent", it) }
        }
        notify(context, notificationId, builder)
    }

    /** Posts the travel card for [trip] (the worker calls this at the scheduled time). */
    fun postTravelCard(context: Context, trip: TripOrTicketItem, nowMillis: Long = System.currentTimeMillis()) {
        val departure = trip.eventStartMillis ?: return
        if (departure + TRAVEL_CARD_AFTER_DEPARTURE_MILLIS <= nowMillis) return
        val time = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(departure))
        val lines = buildList {
            add(trip.title)
            trip.subtitle.takeIf { it.isNotBlank() && it != trip.title }?.let { add(it) }
            trip.pnrOrCode?.let { add("PNR / booking: $it") }
            add("Departs $time")
        }
        val notificationId = travelNotificationId(trip.messageId)
        val builder = baseBuilder(
            context,
            "${trip.kind.label} today",
            lines.first(),
            lines,
            departure + TRAVEL_CARD_AFTER_DEPARTURE_MILLIS - nowMillis
        ).setContentIntent(openThreadIntent(context, trip.threadKey, trip.messageId, notificationId))
        notify(context, notificationId, builder)
    }

    private fun baseBuilder(
        context: Context,
        title: String,
        text: String,
        lines: List<String>,
        timeoutMillis: Long
    ): NotificationCompat.Builder {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_DAY_CARDS)
            .setSmallIcon(R.drawable.ic_stat_traisms)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_DAY_CARDS)
                    .setSmallIcon(R.drawable.ic_stat_traisms)
                    .setContentTitle(title)
                    .build()
            )
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setTimeoutAfter(timeoutMillis.coerceAtLeast(60_000L))
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_DAY_CARDS) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DAY_CARDS, "Delivery & travel day cards", NotificationManager.IMPORTANCE_LOW)
                .apply {
                    description = "A quiet card on delivery and travel days with the OTP, agent number, PNR and times"
                    setSound(null, null)
                    enableVibration(false)
                }
        )
    }

    private fun openThreadIntent(context: Context, threadKey: String, messageId: Long, notificationId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, threadKey)
            putExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, messageId)
        }
        return PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun dialIntent(context: Context, phone: String, notificationId: Int): PendingIntent? {
        val digits = phone.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } < 6) return null
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            notificationId + 1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun notify(context: Context, id: Int, builder: NotificationCompat.Builder) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (manager.areNotificationsEnabled()) {
                @Suppress("MissingPermission")
                manager.notify(id, builder.build())
            }
        }
    }

    private fun cancel(context: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(id) }
    }
}
