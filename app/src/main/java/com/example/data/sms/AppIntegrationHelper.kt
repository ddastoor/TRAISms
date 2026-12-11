package com.example.data.sms

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderAddressType
import java.util.Locale

enum class SendToDestination(
    val id: String,
    val label: String,
    val targetPackage: String?
) {
    WHATSAPP(
        id = "whatsapp",
        label = "WhatsApp",
        targetPackage = AppIntegrationHelper.PACKAGE_WHATSAPP
    ),
    GOOGLE_TASKS(
        id = "tasks",
        label = "Tasks",
        targetPackage = AppIntegrationHelper.PACKAGE_GOOGLE_TASKS
    ),
    GOOGLE_KEEP(
        id = "keep",
        label = "Notes",
        targetPackage = AppIntegrationHelper.PACKAGE_GOOGLE_KEEP
    ),
    GOOGLE_DOCS(
        id = "docs",
        label = "Document",
        targetPackage = AppIntegrationHelper.PACKAGE_GOOGLE_DOCS
    ),
    GMAIL(
        id = "gmail",
        label = "Email",
        targetPackage = AppIntegrationHelper.PACKAGE_GMAIL
    ),
    GOOGLE_TRANSLATE(
        id = "translate",
        label = "Translate",
        targetPackage = AppIntegrationHelper.PACKAGE_GOOGLE_TRANSLATE
    ),
    OTHER_APP(
        id = "other",
        label = "Other App…",
        targetPackage = null
    )
}

/**
 * 100% offline Android 11-16 package-targeted intent builders and ActivityNotFoundException-safe
 * launchers for Google Workspace and default phone/UPI/Maps/Contacts apps without <queries>.
 */
object AppIntegrationHelper {
    const val PACKAGE_GOOGLE_SHEETS = "com.google.android.apps.docs.editors.sheets"
    const val PACKAGE_GOOGLE_DOCS = "com.google.android.apps.docs.editors.docs"
    const val PACKAGE_GOOGLE_TASKS = "com.google.android.apps.tasks"
    const val PACKAGE_GOOGLE_KEEP = "com.google.android.keep"
    const val PACKAGE_GOOGLE_MEET = "com.google.android.apps.tachyon"
    const val PACKAGE_GOOGLE_CALENDAR = "com.google.android.calendar"
    const val PACKAGE_GPAY_INDIA = "com.google.android.apps.nbu.paisa.user"
    const val PACKAGE_GOOGLE_MAPS = "com.google.android.apps.maps"
    const val PACKAGE_GMAIL = "com.google.android.gm"
    const val PACKAGE_GOOGLE_TRANSLATE = "com.google.android.apps.translate"
    const val PACKAGE_GOOGLE_DRIVE = "com.google.android.apps.docs"
    const val PACKAGE_GOOGLE_PHOTOS = "com.google.android.apps.photos"
    const val PACKAGE_WHATSAPP = "com.whatsapp"
    const val PACKAGE_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    private const val MIME_WILDCARD = "*" + "/" + "*"

    private val nonDigitOrPlusRegex = Regex("[^0-9+]")
    private val allowedMapsHosts = setOf(
        "maps.app.goo.gl",
        "goo.gl",
        "maps.google.com",
        "www.google.com",
        "google.com"
    )

    private fun applyNewTaskIfNeeded(context: Context, intent: Intent) {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun launchWithChooserFallback(
        context: Context,
        targetedIntent: Intent,
        chooserTitle: String,
        useChooserOnFallback: Boolean = true
    ): Boolean {
        val targetedLaunched = runCatching {
            context.startActivity(targetedIntent)
            true
        }.getOrDefault(false)
        if (targetedLaunched) return true
        // Any failure of the targeted app falls back to the user's choice, not just "not installed": OEM builds can
        // freeze or hide an app (SecurityException) while another app handles the same intent fine.
        try {
            val fallbackIntent = Intent(targetedIntent).apply {
                setPackage(null)
            }
            val launchTarget = if (useChooserOnFallback) {
                Intent.createChooser(fallbackIntent, chooserTitle).apply {
                    if ((targetedIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                        clipData = fallbackIntent.clipData
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    applyNewTaskIfNeeded(context, this)
                }
            } else {
                fallbackIntent
            }
            return runCatching {
                context.startActivity(launchTarget)
                true
            }.getOrDefault(false)
        } catch (_: Throwable) {
            return false
        }
    }

    fun buildTargetedFileSendIntent(
        context: Context,
        shareUri: Uri,
        mimeType: String,
        title: String,
        targetPackage: String? = null
    ): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, title, shareUri)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun buildOpenIcsCalendarIntent(
        context: Context,
        shareUri: Uri,
        targetPackage: String? = PACKAGE_GOOGLE_CALENDAR
    ): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareUri, ExportFormat.ICS.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, "Calendar Event", shareUri)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchOpenIcsCalendar(context: Context, shareUri: Uri): Boolean {
        val targeted = buildOpenIcsCalendarIntent(context, shareUri, PACKAGE_GOOGLE_CALENDAR)
        return launchWithChooserFallback(context, targeted, "Open in Calendar", useChooserOnFallback = true)
    }

    fun buildTasksOrKeepShareIntent(
        context: Context,
        subjectTitle: String,
        bodyText: String,
        targetPackage: String? = null
    ): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subjectTitle)
            putExtra(Intent.EXTRA_TEXT, bodyText)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun buildTaskTitleAndBody(msg: SmsMessageEntity, senderDisplay: String): Pair<String, String> {
        val cleanSender = senderDisplay.trim().ifEmpty { msg.rawAddress }
        val subjectTitle = when {
            !msg.mmsSubject.isNullOrBlank() -> "${msg.mmsSubject.trim()} ($cleanSender)".take(100)
            !msg.extractedOtp.isNullOrBlank() -> "OTP / Code from $cleanSender"
            else -> "SMS from $cleanSender"
        }
        val bodyContent = buildString {
            append("From: ")
            append(cleanSender)
            append('\n')
            if (!msg.mmsSubject.isNullOrBlank()) {
                append("Subject: ")
                append(msg.mmsSubject.trim())
                append('\n')
            }
            append(msg.body.ifBlank { msg.mmsSubject.orEmpty() })
        }.trim()
        return subjectTitle to bodyContent
    }

    fun launchAddToTasksOrKeep(context: Context, subjectTitle: String, bodyText: String): Boolean {
        val tasksIntent = buildTasksOrKeepShareIntent(context, subjectTitle, bodyText, PACKAGE_GOOGLE_TASKS)
        try {
            context.startActivity(tasksIntent)
            return true
        } catch (_: Throwable) {
            // Fall through to Google Keep, then chooser (not installed, or frozen / blocked by the OEM)
        }

        val keepIntent = buildTasksOrKeepShareIntent(context, subjectTitle, bodyText, PACKAGE_GOOGLE_KEEP)
        return launchWithChooserFallback(context, keepIntent, "Save to Tasks or Keep", useChooserOnFallback = true)
    }

    fun buildWhatsAppShareText(
        msg: SmsMessageEntity,
        senderDisplay: String,
        includeSenderHeader: Boolean
    ): String {
        if (includeSenderHeader) {
            return buildTaskTitleAndBody(msg, senderDisplay).second
        }
        return msg.body.trim().ifEmpty { msg.mmsSubject?.trim().orEmpty() }
    }

    fun buildWhatsAppSendIntent(
        context: Context,
        bodyText: String,
        attachmentUri: Uri? = null,
        attachmentMimeType: String? = null,
        targetPackage: String? = PACKAGE_WHATSAPP
    ): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            if (attachmentUri != null) {
                type = attachmentMimeType?.takeIf { it.isNotBlank() } ?: MIME_WILDCARD
                putExtra(Intent.EXTRA_STREAM, attachmentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = runCatching {
                    ClipData.newUri(context.contentResolver, "WhatsApp Attachment", attachmentUri)
                }.getOrElse {
                    ClipData.newRawUri("WhatsApp Attachment", attachmentUri)
                }
            } else {
                type = "text/plain"
            }
            putExtra(Intent.EXTRA_TEXT, bodyText)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchWhatsAppSend(
        context: Context,
        bodyText: String,
        attachmentUri: Uri? = null,
        attachmentMimeType: String? = null
    ): Boolean {
        val primary = buildWhatsAppSendIntent(
            context = context,
            bodyText = bodyText,
            attachmentUri = attachmentUri,
            attachmentMimeType = attachmentMimeType,
            targetPackage = PACKAGE_WHATSAPP
        )
        try {
            context.startActivity(primary)
            return true
        } catch (_: Throwable) {
            // Fall through to WhatsApp Business, then system share chooser (not installed, or frozen / blocked by the OEM)
        }

        val business = buildWhatsAppSendIntent(
            context = context,
            bodyText = bodyText,
            attachmentUri = attachmentUri,
            attachmentMimeType = attachmentMimeType,
            targetPackage = PACKAGE_WHATSAPP_BUSINESS
        )
        return launchWithChooserFallback(
            context = context,
            targetedIntent = business,
            chooserTitle = "Send via WhatsApp",
            useChooserOnFallback = true
        )
    }

    fun launchSendToDestination(
        context: Context,
        destination: SendToDestination,
        subjectTitle: String,
        bodyText: String,
        attachmentUri: Uri? = null,
        attachmentMimeType: String? = null
    ): Boolean {
        if (destination == SendToDestination.WHATSAPP) {
            return launchWhatsAppSend(
                context = context,
                bodyText = bodyText,
                attachmentUri = attachmentUri,
                attachmentMimeType = attachmentMimeType
            )
        }
        if (destination == SendToDestination.GMAIL) {
            return launchEmailStatementViaGmail(
                context = context,
                subject = subjectTitle,
                bodyText = bodyText,
                attachmentUri = attachmentUri,
                attachmentMimeType = attachmentMimeType?.takeIf { it.isNotBlank() } ?: MIME_WILDCARD
            )
        }
        if (destination == SendToDestination.GOOGLE_TRANSLATE) {
            return launchGoogleTranslate(context, bodyText)
        }
        if (destination == SendToDestination.GOOGLE_DOCS) {
            val stagedHtmlUri = MessageExportEngine.stageSingleNoteHtmlForDocs(
                context = context,
                title = subjectTitle,
                bodyText = bodyText
            ).getOrNull()
            if (stagedHtmlUri != null) {
                val docsViewIntent = MessageExportEngine.buildOpenInGoogleDocsIntent(
                    context = context,
                    shareUri = stagedHtmlUri,
                    title = subjectTitle,
                    targetPackage = PACKAGE_GOOGLE_DOCS
                )
                return launchWithChooserFallback(
                    context = context,
                    targetedIntent = docsViewIntent,
                    chooserTitle = "Send to ${destination.label}",
                    useChooserOnFallback = true
                )
            }
        }
        val pkg = destination.targetPackage
        if (!pkg.isNullOrBlank()) {
            val targeted = buildTasksOrKeepShareIntent(context, subjectTitle, bodyText, pkg).apply {
                if (attachmentUri != null && (destination == SendToDestination.GOOGLE_KEEP || destination == SendToDestination.OTHER_APP)) {
                    type = attachmentMimeType?.takeIf { it.isNotBlank() } ?: MIME_WILDCARD
                    putExtra(Intent.EXTRA_STREAM, attachmentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = ClipData.newUri(context.contentResolver, "Attachment", attachmentUri)
                }
            }
            return launchWithChooserFallback(
                context = context,
                targetedIntent = targeted,
                chooserTitle = "Send to ${destination.label}",
                useChooserOnFallback = true
            )
        }
        val generic = buildTasksOrKeepShareIntent(context, subjectTitle, bodyText, null).apply {
            if (attachmentUri != null) {
                type = attachmentMimeType?.takeIf { it.isNotBlank() } ?: MIME_WILDCARD
                putExtra(Intent.EXTRA_STREAM, attachmentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newUri(context.contentResolver, "Attachment", attachmentUri)
            }
        }
        val chooser = Intent.createChooser(generic, "Send message to").apply {
            applyNewTaskIfNeeded(context, this)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun buildJoinMeetingIntent(
        context: Context,
        meetingUrl: String,
        targetPackage: String? = null
    ): Intent? {
        val trimmed = meetingUrl.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        if (scheme !in setOf("https", "http") || host.isNullOrBlank()) {
            return null
        }
        return Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchJoinMeeting(context: Context, meetingUrl: String): Boolean {
        val probe = buildJoinMeetingIntent(context, meetingUrl, null) ?: return false
        val host = probe.data?.host?.lowercase(Locale.ROOT).orEmpty()
        val targeted = if (host.contains("meet.google.com")) {
            buildJoinMeetingIntent(context, meetingUrl, PACKAGE_GOOGLE_MEET) ?: probe
        } else {
            probe
        }
        return launchWithChooserFallback(context, targeted, "Join Meeting", useChooserOnFallback = false)
    }

    fun buildStartGoogleMeetIntent(
        context: Context,
        targetPackage: String? = PACKAGE_GOOGLE_MEET
    ): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://meet.google.com/new")).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchStartGoogleMeet(context: Context): Boolean {
        val targeted = buildStartGoogleMeetIntent(context, PACKAGE_GOOGLE_MEET)
        return launchWithChooserFallback(context, targeted, "Start Google Meet", useChooserOnFallback = false)
    }

    fun sanitizeDialNumber(rawNumber: String): String {
        val unwrapped = PhoneAndSenderNormalizer.unwrapTransportAddress(rawNumber).ifBlank { rawNumber.trim() }
        val withoutPrefix = if (unwrapped.startsWith("NUM_", ignoreCase = true)) {
            unwrapped.substring(4)
        } else {
            unwrapped
        }
        if (withoutPrefix.any { it.isLetter() }) return ""
        val stripped = nonDigitOrPlusRegex.replace(withoutPrefix, "")
        if (stripped.isEmpty()) return ""
        val hasLeadingPlus = stripped.startsWith('+')
        val digits = stripped.filter { it.isDigit() }
        if (digits.length < 3) return ""
        return if (hasLeadingPlus) "+$digits" else digits
    }

    fun isCallableSender(rawAddress: String, groupRecipients: List<String> = emptyList()): Boolean {
        if (groupRecipients.size > 1 || rawAddress.startsWith("GRP_")) return false
        if (rawAddress.startsWith("NUM_")) {
            return sanitizeDialNumber(rawAddress).count { it.isDigit() } >= 7
        }
        return PhoneAndSenderNormalizer.classifySenderType(rawAddress) == SenderAddressType.FULL_NUMERIC_PHONE
    }

    fun buildDialIntent(context: Context, phoneNumber: String): Intent? {
        val cleaned = sanitizeDialNumber(phoneNumber)
        if (cleaned.count { it.isDigit() } < 3) return null
        return Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleaned")).apply {
            applyNewTaskIfNeeded(context, this)
        }
    }

    /** "Add to existing contact": the contacts app's picker, then the chosen contact opens with this number added. */
    fun launchAddToExistingContact(context: Context, phone: String): Boolean {
        val intent = Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
            type = android.provider.ContactsContract.Contacts.CONTENT_ITEM_TYPE
            putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, phone.trim())
        }.also { applyNewTaskIfNeeded(context, it) }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /**
     * "Search image": hands a photo to Google Lens (or the Google app that hosts it on most phones), else to any app
     * that accepts a shared image (Samsung Bixby Vision, Microsoft Lens, a browser...). Nothing is uploaded by MySms.
     */
    fun launchImageSearch(context: Context, imageUri: Uri, mimeType: String = "image/*"): Boolean {
        val base = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, imageUri)
            clipData = android.content.ClipData.newRawUri("image", imageUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        for (pkg in listOf("com.google.ar.lens", "com.google.android.googlequicksearchbox")) {
            val targeted = Intent(base).setPackage(pkg).also { applyNewTaskIfNeeded(context, it) }
            if (runCatching { context.startActivity(targeted) }.isSuccess) return true
        }
        val chooser = Intent.createChooser(base, "Search image with").also { applyNewTaskIfNeeded(context, it) }
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    fun launchDialer(context: Context, phoneNumber: String): Boolean {
        val intent = buildDialIntent(context, phoneNumber) ?: return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildUpiPayIntent(
        context: Context,
        upiUriString: String,
        targetPackage: String? = null
    ): Intent? {
        val trimmed = upiUriString.trim()
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("upi", ignoreCase = true)) return null
        val pa = uri.getQueryParameter("pa")?.trim()
        if (pa.isNullOrBlank() || '@' !in pa) return null
        return Intent(Intent.ACTION_VIEW, uri).apply {
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    /**
     * Opens the user's UPI app (their default, or Android's picker): PhonePe, Paytm, BHIM, a bank app or Google Pay.
     * Earlier builds forced Google Pay whenever it was installed, bypassing the app the user actually pays with.
     */
    fun launchUpiPay(context: Context, upiUriString: String): Boolean {
        val upiIntent = buildUpiPayIntent(context, upiUriString, targetPackage = null) ?: return false
        return runCatching {
            context.startActivity(upiIntent)
            true
        }.getOrDefault(false)
    }

    /** Pays a bill from its SMS payment link; a bill without one has nothing a UPI app could accept. */
    fun launchBillUpiOrGpay(context: Context, upiPayUri: String?): Boolean {
        if (upiPayUri.isNullOrBlank()) return false
        return launchUpiPay(context, upiPayUri)
    }

    fun buildEmailStatementIntent(
        context: Context,
        subject: String,
        bodyText: String,
        attachmentUri: Uri? = null,
        attachmentMimeType: String = "text/csv",
        targetPackage: String? = PACKAGE_GMAIL
    ): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = if (attachmentUri != null) attachmentMimeType else "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, bodyText)
            if (attachmentUri != null) {
                putExtra(Intent.EXTRA_STREAM, attachmentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newUri(context.contentResolver, subject, attachmentUri)
            }
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchEmailStatementViaGmail(
        context: Context,
        subject: String,
        bodyText: String,
        attachmentUri: Uri? = null,
        attachmentMimeType: String = "text/csv"
    ): Boolean {
        val targeted = buildEmailStatementIntent(
            context = context,
            subject = subject,
            bodyText = bodyText,
            attachmentUri = attachmentUri,
            attachmentMimeType = attachmentMimeType,
            targetPackage = PACKAGE_GMAIL
        )
        return launchWithChooserFallback(
            context = context,
            targetedIntent = targeted,
            chooserTitle = "Email Statement",
            useChooserOnFallback = true
        )
    }

    fun buildMapsIntent(
        context: Context,
        geoOrMapsUri: String,
        targetPackage: String? = PACKAGE_GOOGLE_MAPS
    ): Intent? {
        val trimmed = geoOrMapsUri.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val isValidGeo = scheme == "geo"
        val isValidMapsHttp = scheme in setOf("https", "http") &&
            uri.host?.lowercase(Locale.ROOT)?.let { host ->
                host in allowedMapsHosts || host.endsWith(".google.com")
            } == true
        if (!isValidGeo && !isValidMapsHttp) return null
        return Intent(Intent.ACTION_VIEW, uri).apply {
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchOpenInMaps(context: Context, geoOrMapsUri: String): Boolean {
        val targeted = buildMapsIntent(context, geoOrMapsUri, PACKAGE_GOOGLE_MAPS) ?: return false
        if (launchWithChooserFallback(context, targeted, "Open in Maps", useChooserOnFallback = false)) return true
        // No app handles geo: at all (Maps disabled, some AOSP / Huawei builds): show the same place on
        // maps.google.com in the browser instead of failing.
        val query = mapsWebFallbackQuery(geoOrMapsUri) ?: return false
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(query)}"))
            .apply { applyNewTaskIfNeeded(context, this) }
        return runCatching {
            context.startActivity(web)
            true
        }.getOrDefault(false)
    }

    /** The place in a geo: link ("geo:0,0?q=MG+Road" or "geo:12.97,77.59"); geo: is opaque, so parsed by hand. */
    internal fun mapsWebFallbackQuery(geoOrMapsUri: String): String? {
        val trimmed = geoOrMapsUri.trim()
        if (!trimmed.startsWith("geo:", ignoreCase = true)) return null
        val q = trimmed.substringAfter("q=", "").substringBefore('&')
        if (q.isNotBlank()) return Uri.decode(q).trim()
        return trimmed.substring(4).substringBefore('?').takeIf { it.isNotBlank() && it != "0,0" }
    }

    fun buildInsertContactIntent(
        context: Context,
        phone: String?,
        name: String? = null,
        email: String? = null,
        organization: String? = null
    ): Intent {
        return Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            val cleanPhone = phone?.takeIf { it.isNotBlank() }?.let { raw ->
                sanitizeDialNumber(raw).ifBlank { raw.trim() }
            }
            if (!cleanPhone.isNullOrBlank()) {
                putExtra(ContactsContract.Intents.Insert.PHONE, cleanPhone)
            }
            name?.trim()?.takeIf { it.isNotEmpty() }?.let {
                putExtra(ContactsContract.Intents.Insert.NAME, it)
            }
            email?.trim()?.takeIf { it.isNotEmpty() }?.let {
                putExtra(ContactsContract.Intents.Insert.EMAIL, it)
            }
            organization?.trim()?.takeIf { it.isNotEmpty() }?.let {
                putExtra(ContactsContract.Intents.Insert.COMPANY, it)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchInsertContact(
        context: Context,
        phone: String?,
        name: String? = null,
        email: String? = null,
        organization: String? = null
    ): Boolean {
        val intent = buildInsertContactIntent(context, phone, name, email, organization)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildGoogleTranslateProcessTextIntent(
        context: Context,
        textToTranslate: String,
        targetPackage: String? = PACKAGE_GOOGLE_TRANSLATE
    ): Intent? {
        val trimmed = textToTranslate.trim()
        if (trimmed.isEmpty()) return null
        return Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, trimmed)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchGoogleTranslate(context: Context, textToTranslate: String): Boolean {
        val trimmed = textToTranslate.trim()
        if (trimmed.isEmpty()) return false
        val processTextIntent = buildGoogleTranslateProcessTextIntent(context, trimmed, PACKAGE_GOOGLE_TRANSLATE)
        if (processTextIntent != null) {
            try {
                context.startActivity(processTextIntent)
                return true
            } catch (_: Throwable) {
                // No Google Translate (common on Samsung / Xiaomi): try any translator next
            }
        }
        // Any app that handles "process text" (Microsoft Translator, DeepL, Samsung / Xiaomi translators). Started
        // directly rather than in a chooser: with no handler a chooser would be an empty dead end, while a direct
        // start fails cleanly to the share sheet below. Package visibility stays limited to the TTS engine.
        val anyTranslator = buildGoogleTranslateProcessTextIntent(context, trimmed, targetPackage = null)
        if (anyTranslator != null && runCatching { context.startActivity(anyTranslator) }.isSuccess) {
            return true
        }
        val targetedSend = buildTasksOrKeepShareIntent(
            context = context,
            subjectTitle = "Translate SMS",
            bodyText = trimmed,
            targetPackage = PACKAGE_GOOGLE_TRANSLATE
        )
        return launchWithChooserFallback(
            context = context,
            targetedIntent = targetedSend,
            chooserTitle = "Translate SMS",
            useChooserOnFallback = true
        )
    }

    fun buildOpenInGooglePhotosIntent(
        context: Context,
        contentUri: Uri,
        mimeType: String,
        targetPackage: String? = PACKAGE_GOOGLE_PHOTOS
    ): Intent {
        val safeMime = mimeType.trim().ifEmpty { "image/*" }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, safeMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, "MMS Media", contentUri)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchOpenInGooglePhotos(
        context: Context,
        contentUri: Uri,
        mimeType: String
    ): Boolean {
        val targeted = buildOpenInGooglePhotosIntent(context, contentUri, mimeType, PACKAGE_GOOGLE_PHOTOS)
        return launchWithChooserFallback(
            context = context,
            targetedIntent = targeted,
            chooserTitle = "Open in Photos",
            useChooserOnFallback = true
        )
    }

    fun buildSaveToGoogleDriveIntent(
        context: Context,
        contentUri: Uri,
        mimeType: String,
        fileName: String? = null,
        targetPackage: String? = PACKAGE_GOOGLE_DRIVE
    ): Intent {
        val safeMime = mimeType.trim().ifEmpty { MIME_WILDCARD }
        val title = fileName?.trim()?.takeIf { it.isNotEmpty() } ?: "MySms Attachment"
        return Intent(Intent.ACTION_SEND).apply {
            type = safeMime
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, title, contentUri)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            applyNewTaskIfNeeded(context, this)
        }
    }

    fun launchSaveToGoogleDrive(
        context: Context,
        contentUri: Uri,
        mimeType: String,
        fileName: String? = null
    ): Boolean {
        val targeted = buildSaveToGoogleDriveIntent(context, contentUri, mimeType, fileName, PACKAGE_GOOGLE_DRIVE)
        return launchWithChooserFallback(
            context = context,
            targetedIntent = targeted,
            chooserTitle = "Save file with",
            useChooserOnFallback = true
        )
    }

    /**
     * Returns true ONLY when [rawAddress] represents a real dialable numeric phone number (7–15 digits)
     * — never alphanumeric bank/brand headers, RBM agents, placeholders, or group threads.
     */
    fun isNumericPhoneAddress(rawAddress: String, threadKey: String = rawAddress): Boolean {
        if (threadKey.startsWith("GRP_") || threadKey.startsWith("MERGED_BRAND|")) return false
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it.isLetter() }) return false
        val digits = trimmed.filter { it.isDigit() }
        return digits.length in 7..15
    }

    /**
     * Normalizes a phone address into a dialable `tel:` string (preserving leading `+`).
     */
    fun normalizeDialablePhone(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        return if (trimmed.startsWith("+")) "+$digits" else digits
    }

    /**
     * Normalizes a phone address for `https://wa.me/<digits>` (E.164 digits without `+`; defaults
     * 10-digit Indian mobile numbers to `91<digits>` when no country code is present).
     */
    fun normalizeWhatsAppPhoneDigits(rawAddress: String, defaultCountryCode: String = "91"): String {
        val trimmed = rawAddress.trim()
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length < 7) return ""
        return when {
            trimmed.startsWith("+") -> digits
            digits.startsWith("00") && digits.length > 9 -> digits.drop(2)
            digits.length == 11 && digits.startsWith("0") -> defaultCountryCode + digits.drop(1)
            digits.length == 10 -> defaultCountryCode + digits
            else -> digits
        }
    }

    /**
     * Opens Android's standard dialer (`ACTION_DIAL`) pre-filled with the number — zero `CALL_PHONE`
     * permission and never initiates a call automatically.
     */
    fun launchDirectPhoneDialer(context: Context, rawAddress: String): Boolean {
        val dialable = normalizeDialablePhone(rawAddress)
        if (dialable.isEmpty()) return false
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialable")).apply {
            applyNewTaskIfNeeded(context, this)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private val isoCountryCallingCodes = mapOf(
        "IN" to "91",
        "US" to "1",
        "CA" to "1",
        "GB" to "44",
        "UK" to "44",
        "AU" to "61",
        "NZ" to "64",
        "SG" to "65",
        "AE" to "971",
        "SA" to "966",
        "DE" to "49",
        "FR" to "33",
        "NL" to "31",
        "ES" to "34",
        "IT" to "39",
        "JP" to "81",
        "KR" to "82",
        "BR" to "55",
        "MX" to "52",
        "ZA" to "27",
        "MY" to "60",
        "ID" to "62",
        "PH" to "63"
    )

    internal fun resolveDefaultCountryCallingCode(context: Context): String {
        val tm = runCatching {
            context.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
        }.getOrNull()
        val iso = listOfNotNull(
            runCatching { tm?.networkCountryIso }.getOrNull(),
            runCatching { tm?.simCountryIso }.getOrNull(),
            Locale.getDefault().country
        )
            .map { it.trim().uppercase(Locale.ROOT) }
            .firstOrNull { it.length == 2 }
        return iso?.let { isoCountryCallingCodes[it] } ?: "91"
    }

    /**
     * Opens a WhatsApp chat directly with [rawAddress] using standard `ACTION_VIEW` on
     * `https://wa.me/<digits>` — tries WhatsApp (`com.whatsapp`), then WhatsApp Business
     * (`com.whatsapp.w4b`), then generic `ACTION_VIEW`. Zero accessibility permissions, zero
     * `<queries>`, and never starts a call automatically.
     */
    fun launchDirectWhatsAppChat(context: Context, rawAddress: String): Boolean {
        val callingCode = resolveDefaultCountryCallingCode(context)
        val waDigits = normalizeWhatsAppPhoneDigits(rawAddress, defaultCountryCode = callingCode)
        if (waDigits.isEmpty()) return false
        val waUri = Uri.parse("https://wa.me/$waDigits")
        for (pkg in listOf(PACKAGE_WHATSAPP, PACKAGE_WHATSAPP_BUSINESS, null)) {
            val intent = Intent(Intent.ACTION_VIEW, waUri).apply {
                if (pkg != null) setPackage(pkg)
                applyNewTaskIfNeeded(context, this)
            }
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }
}
