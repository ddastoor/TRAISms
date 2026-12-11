package com.example.data.sms

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import java.util.Calendar

/** A saved contact whose birthday is today, with a number to text. */
data class BirthdayContact(val contactId: Long, val name: String, val phoneNumber: String)

/**
 * Birthday wishes: once a morning, a notification for each saved contact whose birthday (from the phone's own
 * Contacts) is today, with "Wish" that opens MySms with a ready message. MySms never sends it by itself — the user
 * reviews it and taps Send. Uses READ_CONTACTS, which MySms already has for contact names.
 */
object BirthdayWishes {

    const val CHANNEL_BIRTHDAYS = "traisms_birthdays_v1"
    private const val NOTIFICATION_ID_BASE = 490_000_000

    fun wishText(firstName: String): String = "Happy birthday $firstName! Wishing you a wonderful year ahead."

    /** True when [startDate] ("1990-12-11", "--12-11" or "12-11") falls on [month] (0-based) / [day]. */
    fun isBirthdayOn(startDate: String, month: Int, day: Int): Boolean {
        val parts = startDate.trim().trimStart('-').split('-').filter { it.isNotEmpty() }
        if (parts.size < 2) return false
        val m = parts[parts.size - 2].toIntOrNull() ?: return false
        val d = parts[parts.size - 1].take(2).toIntOrNull() ?: return false
        return m - 1 == month && d == day
    }

    fun findTodaysBirthdays(context: Context, nowMillis: Long = System.currentTimeMillis()): List<BirthdayContact> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val today = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val month = today.get(Calendar.MONTH)
        val day = today.get(Calendar.DAY_OF_MONTH)
        val resolver = context.contentResolver
        val birthdays = LinkedHashMap<Long, String>()
        runCatching {
            resolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(
                    ContactsContract.Data.CONTACT_ID,
                    ContactsContract.Data.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Event.START_DATE
                ),
                "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Event.TYPE} = ?",
                arrayOf(
                    ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString()
                ),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1)?.trim().orEmpty()
                    val date = c.getString(2).orEmpty()
                    if (name.isNotEmpty() && isBirthdayOn(date, month, day)) birthdays[id] = name
                }
            }
        }
        return birthdays.mapNotNull { (id, name) ->
            val number = runCatching {
                resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(id.toString()),
                    null
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            BirthdayContact(id, name, number)
        }
    }

    fun postWishNotification(context: Context, contact: BirthdayContact) {
        ensureChannel(context)
        val firstName = contact.name.substringBefore(' ').ifBlank { contact.name }
        val composeIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(contact.phoneNumber)}")).apply {
            setClass(context, MainActivity::class.java)
            putExtra("sms_body", wishText(firstName))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val notificationId = NOTIFICATION_ID_BASE + Math.floorMod(contact.contactId.hashCode(), 1_000_000)
        val wish = PendingIntent.getActivity(
            context,
            notificationId,
            composeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_BIRTHDAYS)
            .setSmallIcon(R.drawable.ic_stat_traisms)
            .setContentTitle("It's ${contact.name}'s birthday today")
            .setContentText("Tap to write a wish. Nothing is sent until you tap Send.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(wish)
            .addAction(0, "Wish $firstName", wish)
            .setAutoCancel(true)
            .build()
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (manager.areNotificationsEnabled()) {
                @Suppress("MissingPermission")
                manager.notify(notificationId, notification)
            }
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_BIRTHDAYS) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_BIRTHDAYS, "Birthday wishes", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A morning note when a saved contact has a birthday, with a ready-to-send wish"
            }
        )
    }
}
