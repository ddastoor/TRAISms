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
