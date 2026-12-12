package com.example.data.sms

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.classifier.PhoneAndSenderNormalizer

/**
 * Direct share: people you text appear as targets in Android's share sheet (and as long-press launcher shortcuts).
 * Sharing to one opens MySms' composer addressed to that person with the shared text or photo; nothing is sent until
 * the user taps Send.
 */
object ConversationShortcuts {

    /** Must match the share-target category in res/xml/shortcuts.xml. */
    const val SHARE_CATEGORY = "com.traisms.app.category.SHARE_TO_CONVERSATION"
    private const val ID_PREFIX = "convo:"

    fun shortcutIdFor(rawAddress: String): String = ID_PREFIX + rawAddress.trim()

    /** The recipient encoded in a direct-share shortcut id, or null for anything else. */
    fun recipientFromShortcutId(shortcutId: String?): String? =
        shortcutId?.takeIf { it.startsWith(ID_PREFIX) }?.removePrefix(ID_PREFIX)?.trim()?.takeIf { it.isNotEmpty() }

    /** "Add to home screen": asks the launcher to pin a shortcut that opens this conversation. */
    fun requestPinConversation(context: Context, threadKey: String, title: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, threadKey)
        }
        val label = title.ifBlank { threadKey }
        val shortcut = ShortcutInfoCompat.Builder(context, "pin:$threadKey")
            .setShortLabel(label.take(24))
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        return runCatching { ShortcutManagerCompat.requestPinShortcut(context, shortcut, null) }.getOrDefault(false)
    }

    /** Removes the share targets for these conversations (e.g. when they are locked or hidden). */
    fun removeConversationsForThreads(context: Context, threadKeys: Collection<String>) {
        if (threadKeys.isEmpty()) return
        runCatching {
            val ids = ShortcutManagerCompat.getDynamicShortcuts(context)
                .map { it.id }
                .filter { id ->
                    val recipient = recipientFromShortcutId(id) ?: return@filter false
                    PhoneAndSenderNormalizer.normalizeThreadKey(recipient) in threadKeys
                }
            if (ids.isNotEmpty()) removeShortcuts(context, ids)
        }
    }

    /** Removes every person from the share sheet (App Lock turned on). */
    fun removeAllConversations(context: Context) {
        runCatching {
            val ids = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }.filter { it.startsWith(ID_PREFIX) }
            if (ids.isNotEmpty()) removeShortcuts(context, ids)
        }
    }

    /** Dynamic list first, then the long-lived copies the system caches for the share sheet. */
    private fun removeShortcuts(context: Context, ids: List<String>) {
        ShortcutManagerCompat.removeDynamicShortcuts(context, ids)
        runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, ids) }
    }

    /** Publishes (or refreshes) the share target for a person you just texted. Phone numbers only. */
    fun pushConversation(context: Context, rawAddress: String, title: String) {
        val address = rawAddress.trim()
        if (PhoneAndSenderNormalizer.classifySenderType(address) !=
            com.example.domain.classifier.SenderAddressType.FULL_NUMERIC_PHONE
        ) {
            return
        }
        runCatching {
            val label = title.ifBlank { address }
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(address)}"))
                .setClass(context, MainActivity::class.java)
            val shortcut = ShortcutInfoCompat.Builder(context, shortcutIdFor(address))
                .setShortLabel(label.take(24))
                .setLongLabel(label)
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(intent)
                .setLongLived(true)
                .setCategories(setOf(SHARE_CATEGORY))
                .setPerson(Person.Builder().setName(label).setKey(address).build())
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
        }
    }
}
