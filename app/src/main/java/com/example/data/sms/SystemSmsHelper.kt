package com.example.data.sms

import android.Manifest
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.provider.Telephony
import android.telephony.CarrierConfigManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class RawSystemSms(
    val systemId: Long,
    val address: String,
    val body: String,
    val timestampMillis: Long,
    val isIncoming: Boolean,
    val isRead: Boolean,
    /** Telephony.Sms.TYPE of the provider row (sent, outbox, failed, queued, ...). */
    val smsType: Int = Telephony.Sms.MESSAGE_TYPE_INBOX
)

data class PendingMmsAttachment(
    val uri: Uri? = null,
    val contentType: String,
    val fileName: String,
    val localFilePath: String? = null,
    val sizeBytes: Long = 0L,
    val textContent: String? = null
)

data class RawMmsPart(
    val partIndex: Int,
    val contentType: String,
    val fileName: String?,
    val localFilePath: String?,
    val contentId: String?,
    val sizeBytes: Long,
    val textContent: String?
)

data class RawSystemMms(
    val systemMmsId: Long,
    val threadId: Long,
    val fromAddress: String,
    val allAddresses: List<String>,
    val body: String,
    val subject: String?,
    val timestampMillis: Long,
    val isIncoming: Boolean,
    val isRead: Boolean,
    val isRcsBridged: Boolean,
    val parts: List<RawMmsPart>,
    val transactionId: String? = null,
    val messageType: Int = 132,
    val contentLocation: String? = null,
    val messageSizeBytes: Long = 0L,
    val isPendingDownload: Boolean = false,
    val messageBox: Int = Telephony.Mms.MESSAGE_BOX_INBOX
)

data class CarrierMmsSupportStatus(
    val isSupported: Boolean,
    val carrierLabel: String?,
    val userReason: String?
)

class CarrierMmsUnsupportedException(
    val userMessage: String,
    val carrierLabel: String? = null,
    val threadKey: String? = null
) : IllegalStateException(userMessage)

/**
 * Encapsulates OS-level Default SMS Role checks, `Telephony.Sms` & `Telephony.Mms` ContentProvider
 * reads/writes/deletes, `SmsManager.sendMultipartTextMessage`, and OS-brokered carrier
 * `SmsManager.sendMultimediaMessage` / `downloadMultimediaMessage` via FileProvider.
 */
class SystemSmsHelper(private val context: Context) {

    private val appContext = context.applicationContext
    private val transientRequestCodeSeq = AtomicInteger(0)

    @Volatile
    var carrierMmsSupportOverrideForTesting: ((Int) -> CarrierMmsSupportStatus?)? = null

    fun checkCarrierMmsSupport(subscriptionId: Int = -1): CarrierMmsSupportStatus {
        carrierMmsSupportOverrideForTesting?.invoke(subscriptionId)?.let { return it }
        val effectiveSubId = resolveEffectiveSubscriptionId(subscriptionId)
        val carrierConfig = runCatching { resolveSmsManager(subscriptionId)?.carrierConfigValues }.getOrNull()
        val mmsEnabledConfig: Boolean? = if (
            carrierConfig != null &&
            carrierConfig.containsKey(SmsManager.MMS_CONFIG_MMS_ENABLED)
        ) {
            carrierConfig.getBoolean(SmsManager.MMS_CONFIG_MMS_ENABLED, true)
        } else {
            null
        }
        val baseTm = runCatching { appContext.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val subTm = if (effectiveSubId > 0) {
            runCatching { baseTm?.createForSubscriptionId(effectiveSubId) }.getOrNull() ?: baseTm
        } else {
            baseTm
        }
        val simOperatorMccMnc = runCatching { subTm?.simOperator }.getOrNull()
        val networkOperatorMccMnc = runCatching { subTm?.networkOperator }.getOrNull()
        var simOperatorName = runCatching { subTm?.simOperatorName }.getOrNull()
        val networkOperatorName = runCatching { subTm?.networkOperatorName }.getOrNull()

        if (simOperatorName.isNullOrBlank()) {
            val slotMatch = runCatching {
                val slots = SimSubscriptionHelper.getActiveSimSlots(appContext)
                if (effectiveSubId > 0) {
                    slots.firstOrNull { it.subscriptionId == effectiveSubId }
                } else {
                    slots.firstOrNull()
                }
            }.getOrNull()
            val slotLabel = slotMatch?.let { it.carrierName.ifBlank { it.displayName } }?.takeIf { it.isNotBlank() }
            if (slotLabel != null) {
                simOperatorName = slotLabel
            }
        }

        return evaluateCarrierMmsSupport(
            mmsEnabledConfig = mmsEnabledConfig,
            simOperatorMccMnc = simOperatorMccMnc,
            networkOperatorMccMnc = networkOperatorMccMnc,
            simOperatorName = simOperatorName,
            networkOperatorName = networkOperatorName
        )
    }

    fun isDefaultSmsApp(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = appContext.getSystemService(RoleManager::class.java)
                roleManager?.isRoleHeld(RoleManager.ROLE_SMS) == true
            } else {
                Telephony.Sms.getDefaultSmsPackage(appContext) == appContext.packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    fun createDefaultSmsRequestIntent(): Intent? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = appContext.getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_SMS)) {
                    roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)
                } else {
                    createFallbackDefaultSmsIntent()
                }
            } else {
                createFallbackDefaultSmsIntent()
            }
        } catch (_: Exception) {
            createFallbackDefaultSmsIntent()
        }
    }

    fun createFallbackDefaultSmsIntent(): Intent {
        return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).apply {
            putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, appContext.packageName)
        }
    }

    /**
     * Returns true when TRAISms appears to have been sideloaded outside a trusted app store
     * (e.g. GitHub Releases APK via browser or file manager).
     *
     * Uses strictly public SDK APIs guarded across `minSdk 24` through `compileSdk 36.1`.
     */
    fun isSideloadedInstall(): Boolean {
        return runCatching {
            val pm = appContext.packageManager
            val packageName = appContext.packageName
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val sourceInfo = pm.getInstallSourceInfo(packageName)
                when (sourceInfo.packageSource) {
                    PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE,
                    PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE -> true
                    PackageInstaller.PACKAGE_SOURCE_STORE -> false
                    else -> sourceInfo.installingPackageName !in TRUSTED_STORE_INSTALLERS
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val installer = pm.getInstallSourceInfo(packageName).installingPackageName
                installer !in TRUSTED_STORE_INSTALLERS
            } else {
                @Suppress("DEPRECATION")
                val installer = pm.getInstallerPackageName(packageName)
                installer !in TRUSTED_STORE_INSTALLERS
            }
        }.getOrDefault(false)
    }

    /**
     * Returns true on Android 15+ (API 35+) when TRAISms is sideloaded and does not yet hold
     * `ROLE_SMS` — the condition under which Android Enhanced Confirmation Mode (ECM) blocks
     * Default SMS assignment until "Allow restricted settings" is enabled in App Info.
     *
     * Uses public SDK APIs only (`EnhancedConfirmationManager` is `@SystemApi` and privileged).
     */
    fun isSmsRoleRestricted(): Boolean {
        return !isDefaultSmsApp() &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            isSideloadedInstall()
    }

    /**
     * Builds an Intent for Android's System App Info screen for TRAISms
     * (`Settings.ACTION_APPLICATION_DETAILS_SETTINGS`), where users on Android 13–16 tap
     * `⋮ → Allow restricted settings`.
     */
    fun buildAppInfoSettingsIntent(): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", appContext.packageName, null)
        }
    }

    /**
     * Builds an Intent for Android's Default Apps settings screen
     * (`Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS`, API 24+).
     */
    fun buildDefaultAppsSettingsIntent(): Intent {
        return Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }

    fun hasReadSmsPermission(): Boolean {
        return isDefaultSmsApp() || ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasSendSmsPermission(): Boolean {
        return isDefaultSmsApp() || ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasReceiveSmsPermission(): Boolean {
        return isDefaultSmsApp() || ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECEIVE_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasPostNotificationsPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    fun getMissingCompanionPermissions(): List<String> {
        val missing = ArrayList<String>()
        if (!hasContactsPermission()) {
            missing.add(Manifest.permission.READ_CONTACTS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission()) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!isDefaultSmsApp()) {
            val nonDefaultPerms = listOf(
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.RECEIVE_MMS
            )
            for (perm in nonDefaultPerms) {
                if (ContextCompat.checkSelfPermission(appContext, perm) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(perm)
                }
            }
        }
        return missing
    }

    fun isRunningOnEmulator(): Boolean {
        val fingerprint = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val product = Build.PRODUCT.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        val board = Build.BOARD.lowercase()
        val device = Build.DEVICE.lowercase()
        // Strong emulator signals only: custom ROMs on real Xiaomi / OnePlus phones are often signed with "test-keys"
        // and "emu" appears in real device codenames, and a phone misread as an emulator records failed sends as sent.
        return fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            model.contains("sdk") ||
            model.contains("emulator") ||
            model.contains("gphone") ||
            model.contains("cuttlefish") ||
            model.contains("android sdk") ||
            product.contains("sdk") ||
            product.contains("cutf") ||
            product.contains("cf_") ||
            product.contains("vsoc") ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            hardware.contains("cutf") ||
            hardware.contains("vsoc") ||
            board.contains("cutf") ||
            board.contains("vsoc") ||
            device.contains("vsoc")
    }

    fun getSystemSmsCount(): Int {
        if (!hasReadSmsPermission()) return 0
        return runCatching {
            appContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                null,
                null,
                null
            )?.use { it.count } ?: 0
        }.getOrDefault(0)
    }

    /**
     * Streams existing device SMS messages in chunks of [batchSize] (default 500)
     * from `content://sms` without loading the entire cursor into memory at once.
     */
    suspend fun readSystemSmsInBatches(
        batchSize: Int = 500,
        skipIds: Set<Long>,
        onBatch: suspend (List<RawSystemSms>) -> Unit
    ) {
        if (!hasReadSmsPermission()) return

        val safeBatchSize = batchSize.coerceAtLeast(1)
        val primaryProjection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ
        )
        val fallbackProjection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ
        )

        // Cheap first pass over ids only. On most syncs (every resume, and after MySms' own writes) nothing is new,
        // and the full scan used to stream every message's text out of the SMS store just to skip it.
        val newIds = findSmsIdsNotIn(skipIds)
        if (newIds != null && newIds.isEmpty()) return
        val targetedSelection = if (newIds != null && newIds.size <= TARGETED_SCAN_MAX_IDS) {
            "${Telephony.Sms._ID} IN (${newIds.joinToString(",")})"
        } else {
            null
        }

        var threadAddressIndex: Map<Long, List<String>>? = null
        val buffer = ArrayList<RawSystemSms>(safeBatchSize)
        queryWithColumnFallback(
            uri = Telephony.Sms.CONTENT_URI,
            primaryProjection = primaryProjection,
            fallbackProjection = fallbackProjection,
            selection = targetedSelection,
            selectionArgs = null,
            sortOrder = "${Telephony.Sms.DATE} DESC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
            val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
            val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
            val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
            val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)

            while (cursor.moveToNext()) {
                if (idIdx < 0) continue
                val sysId = cursor.getLong(idIdx)
                if (sysId in skipIds) continue
                val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx) else 0L
                var address = if (addrIdx >= 0) cursor.getString(addrIdx)?.trim().orEmpty() else ""
                val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                if (PhoneAndSenderNormalizer.isPlaceholderSender(address) && threadId > 0L) {
                    val idxMap = threadAddressIndex ?: buildThreadAddressIndex().also { threadAddressIndex = it }
                    val resolved = idxMap[threadId]?.firstOrNull { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                        ?: lookupSmsThreadAddresses(threadId).firstOrNull { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                    if (!resolved.isNullOrBlank()) {
                        address = resolved
                    }
                }
                if (address.isEmpty() && body.isEmpty()) continue

                val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                val date = PhoneAndSenderNormalizer.normalizeEpochMillis(rawDate, System.currentTimeMillis())
                val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                // Unsent drafts (from this or a previous SMS app) are not messages; importing them showed them as
                // sent bubbles.
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                val isIncoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX || type == Telephony.Sms.MESSAGE_TYPE_ALL
                val isRead = (if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true) || !isIncoming

                buffer.add(
                    RawSystemSms(
                        systemId = sysId,
                        address = address.ifEmpty { "UNKNOWN" },
                        body = body,
                        timestampMillis = date,
                        isIncoming = isIncoming,
                        isRead = isRead,
                        smsType = type
                    )
                )

                if (buffer.size >= safeBatchSize) {
                    onBatch(buffer.toList())
                    buffer.clear()
                }
            }
        }

        if (buffer.isNotEmpty()) {
            onBatch(buffer.toList())
            buffer.clear()
        }
    }

    /** Ids in the SMS store that aren't in [skipIds] (newest first), or null if the store can't be listed. */
    private fun findSmsIdsNotIn(skipIds: Set<Long>): List<Long>? = runCatching {
        appContext.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID),
            null,
            null,
            "${Telephony.Sms.DATE} DESC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
            if (idIdx < 0) return@use null
            val ids = ArrayList<Long>()
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                if (id !in skipIds) ids.add(id)
            }
            ids
        }
    }.getOrNull()

    /**
     * Streams existing device MMS & RCS-bridged MMS messages in chunks of [batchSize]
     * from `content://mms`, `content://mms/<id>/addr`, and `content://mms/part`.
     */
    suspend fun readSystemMmsInBatches(
        batchSize: Int = 100,
        skipMmsIds: Set<Long>,
        onBatch: suspend (List<RawSystemMms>) -> Unit
    ) {
        if (!hasReadSmsPermission()) return

        val safeBatchSize = batchSize.coerceAtLeast(1)
        val primaryProjection = arrayOf(
            Telephony.Mms._ID,
            Telephony.Mms.THREAD_ID,
            Telephony.Mms.DATE,
            Telephony.Mms.DATE_SENT,
            Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.MESSAGE_TYPE,
            Telephony.Mms.READ,
            Telephony.Mms.SUBJECT,
            Telephony.Mms.SUBJECT_CHARSET,
            Telephony.Mms.CREATOR,
            Telephony.Mms.TRANSACTION_ID,
            Telephony.Mms.CONTENT_LOCATION,
            Telephony.Mms.MESSAGE_SIZE
        )
        val fallbackProjection = arrayOf(
            Telephony.Mms._ID,
            Telephony.Mms.THREAD_ID,
            Telephony.Mms.DATE,
            Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.READ,
            Telephony.Mms.SUBJECT,
            Telephony.Mms.CREATOR,
            Telephony.Mms.TRANSACTION_ID
        )

        var threadAddressIndex: Map<Long, List<String>>? = null
        val buffer = ArrayList<RawSystemMms>(safeBatchSize)
        try {
            queryWithColumnFallback(
                uri = Telephony.Mms.CONTENT_URI,
                primaryProjection = primaryProjection,
                fallbackProjection = fallbackProjection,
                selection = null,
                selectionArgs = null,
                sortOrder = "${Telephony.Mms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Mms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Mms.THREAD_ID)
                val dateIdx = cursor.getColumnIndex(Telephony.Mms.DATE)
                val dateSentIdx = cursor.getColumnIndex(Telephony.Mms.DATE_SENT)
                val boxIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_BOX)
                val mTypeIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Mms.READ)
                val subIdx = cursor.getColumnIndex(Telephony.Mms.SUBJECT)
                val subCsIdx = cursor.getColumnIndex(Telephony.Mms.SUBJECT_CHARSET)
                val creatorIdx = cursor.getColumnIndex(Telephony.Mms.CREATOR)
                val txIdx = cursor.getColumnIndex(Telephony.Mms.TRANSACTION_ID)
                val clIdx = cursor.getColumnIndex(Telephony.Mms.CONTENT_LOCATION)
                val mSizeIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_SIZE)

                while (cursor.moveToNext()) {
                    if (idIdx < 0) continue
                    val mmsId = cursor.getLong(idIdx)
                    if (mmsId in skipMmsIds) continue

                    val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx) else 0L
                    val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val rawDateSent = if (dateSentIdx >= 0) cursor.getLong(dateSentIdx) else 0L
                    val timestampMillis = PhoneAndSenderNormalizer.normalizeEpochMillis(
                        rawTimestamp = if (rawDate > 0L) rawDate else rawDateSent,
                        fallbackMillis = System.currentTimeMillis()
                    )
                    val box = if (boxIdx >= 0 && !cursor.isNull(boxIdx)) cursor.getInt(boxIdx) else Telephony.Mms.MESSAGE_BOX_INBOX
                    val mType = if (mTypeIdx >= 0 && !cursor.isNull(mTypeIdx)) cursor.getInt(mTypeIdx) else 132
                    val isOutgoingBox = box == Telephony.Mms.MESSAGE_BOX_SENT ||
                        box == Telephony.Mms.MESSAGE_BOX_DRAFTS ||
                        box == Telephony.Mms.MESSAGE_BOX_OUTBOX ||
                        box == Telephony.Mms.MESSAGE_BOX_FAILED
                    val isIncoming = !isOutgoingBox
                    val isRead = (if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true) || !isIncoming
                    val rawSubject = if (subIdx >= 0) cursor.getString(subIdx) else null
                    val subCharset = if (subCsIdx >= 0 && !cursor.isNull(subCsIdx)) cursor.getInt(subCsIdx) else 0
                    val subject = decodeMmsSubject(rawSubject, subCharset)
                    val creator = if (creatorIdx >= 0) cursor.getString(creatorIdx).orEmpty() else ""
                    val txId = if (txIdx >= 0) cursor.getString(txIdx)?.trim()?.takeIf { it.isNotEmpty() } else null
                    val contentLocation = if (clIdx >= 0) cursor.getString(clIdx)?.trim()?.takeIf { it.isNotEmpty() } else null
                    val messageSize = if (mSizeIdx >= 0) cursor.getLong(mSizeIdx).coerceAtLeast(0L) else 0L

                    val addrInfo = readMmsAddressesDetailed(mmsId)
                    val partsOutcome = readMmsParts(mmsId)
                    val isPendingDownload = mType == 130 && partsOutcome.parts.isEmpty() && partsOutcome.bodyText.isBlank()

                    if (addrInfo.allAddresses.isEmpty() &&
                        partsOutcome.bodyText.isEmpty() &&
                        partsOutcome.parts.isEmpty() &&
                        subject.isNullOrBlank() &&
                        contentLocation.isNullOrBlank() &&
                        !isPendingDownload
                    ) {
                        continue
                    }

                    val preferredOtherAddrs = if (isIncoming) addrInfo.nonRecipientAddresses else addrInfo.recipientAddresses
                    val needsThreadLookup = PhoneAndSenderNormalizer.isPlaceholderSender(addrInfo.fromAddress) &&
                        preferredOtherAddrs.all { PhoneAndSenderNormalizer.isPlaceholderSender(it) } &&
                        threadId > 0L
                    val idxMap = if (needsThreadLookup) {
                        threadAddressIndex ?: buildThreadAddressIndex().also { threadAddressIndex = it }
                    } else {
                        threadAddressIndex ?: emptyMap()
                    }
                    val resolvedFrom = resolveMmsSenderAddress(
                        explicitFrom = addrInfo.fromAddress,
                        otherAddrs = preferredOtherAddrs,
                        threadId = threadId,
                        threadAddressIndex = idxMap,
                        rbmSenderName = partsOutcome.rbmSenderName,
                        isPendingNotification = isPendingDownload
                    ).let { candidate ->
                        if (PhoneAndSenderNormalizer.isPlaceholderSender(candidate)) {
                            addrInfo.allAddresses.firstOrNull { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                                ?: candidate
                        } else {
                            candidate
                        }
                    }

                    val resolvedAllAddrs = if (addrInfo.allAddresses.isNotEmpty()) {
                        addrInfo.allAddresses
                    } else {
                        listOf(resolvedFrom)
                    }

                    val isRcs = creator.contains("rcs", ignoreCase = true) ||
                        (creator.contains("messaging", ignoreCase = true) && partsOutcome.hasRcsPart) ||
                        partsOutcome.hasRcsPart ||
                        resolvedFrom.contains("@rbm.", ignoreCase = true) ||
                        resolvedFrom.contains(".rcs.", ignoreCase = true) ||
                        resolvedFrom.startsWith("sip:", ignoreCase = true) ||
                        resolvedFrom.startsWith("sips:", ignoreCase = true) ||
                        resolvedFrom.startsWith("rbm:", ignoreCase = true) ||
                        resolvedFrom.startsWith("bot:", ignoreCase = true)

                    buffer.add(
                        RawSystemMms(
                            systemMmsId = mmsId,
                            threadId = threadId,
                            fromAddress = resolvedFrom,
                            allAddresses = resolvedAllAddrs,
                            body = partsOutcome.bodyText,
                            subject = subject,
                            timestampMillis = timestampMillis,
                            isIncoming = isIncoming,
                            isRead = isRead,
                            isRcsBridged = isRcs,
                            parts = partsOutcome.parts,
                            transactionId = txId,
                            messageType = mType,
                            contentLocation = contentLocation,
                            messageSizeBytes = messageSize,
                            isPendingDownload = isPendingDownload,
                            messageBox = box
                        )
                    )

                    if (buffer.size >= safeBatchSize) {
                        onBatch(buffer.toList())
                        buffer.clear()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }

        if (buffer.isNotEmpty()) {
            onBatch(buffer.toList())
            buffer.clear()
        }
    }

    private fun queryWithColumnFallback(
        uri: Uri,
        primaryProjection: Array<String>,
        fallbackProjection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): Cursor? {
        val attempts = buildList<Pair<Array<String>?, String?>> {
            add(primaryProjection to sortOrder)
            if (fallbackProjection != null) {
                add(fallbackProjection to sortOrder)
                if (sortOrder != null) {
                    add(fallbackProjection to null)
                }
            } else if (sortOrder != null) {
                add(primaryProjection to null)
            }
            add(null to null)
        }
        for ((proj, order) in attempts) {
            try {
                val cursor = appContext.contentResolver.query(uri, proj, selection, selectionArgs, order)
                if (cursor != null) return cursor
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun buildThreadAddressIndex(): Map<Long, List<String>> {
        val canonicalById = HashMap<Long, String>()
        runCatching {
            queryWithColumnFallback(
                uri = Uri.parse("content://mms-sms/canonical-addresses"),
                primaryProjection = arrayOf("_id", "address"),
                fallbackProjection = null,
                selection = null,
                selectionArgs = null,
                sortOrder = null
            )?.use { c ->
                val idCol = c.getColumnIndex("_id")
                val addrCol = c.getColumnIndex("address")
                while (c.moveToNext()) {
                    val id = if (idCol >= 0) c.getLong(idCol) else continue
                    val addr = if (addrCol >= 0) c.getString(addrCol)?.trim().orEmpty() else ""
                    if (!PhoneAndSenderNormalizer.isPlaceholderSender(addr)) {
                        canonicalById[id] = addr
                    }
                }
            }
        }

        if (canonicalById.isEmpty()) return emptyMap()

        val result = HashMap<Long, List<String>>()
        runCatching {
            queryWithColumnFallback(
                uri = Uri.parse("content://mms-sms/conversations?simple=true"),
                primaryProjection = arrayOf("_id", "recipient_ids"),
                fallbackProjection = null,
                selection = null,
                selectionArgs = null,
                sortOrder = null
            )?.use { c ->
                val idCol = c.getColumnIndex("_id")
                val recCol = c.getColumnIndex("recipient_ids")
                while (c.moveToNext()) {
                    val threadId = if (idCol >= 0) c.getLong(idCol) else continue
                    val recIdsRaw = if (recCol >= 0) c.getString(recCol)?.trim().orEmpty() else ""
                    if (recIdsRaw.isEmpty()) continue
                    val addrs = recIdsRaw.split(Regex("\\s+"))
                        .mapNotNull { it.toLongOrNull()?.let { cid -> canonicalById[cid] } }
                        .distinct()
                    if (addrs.isNotEmpty()) {
                        result[threadId] = addrs
                    }
                }
            }
        }
        return result
    }

    private fun lookupSmsThreadAddresses(threadId: Long): List<String> {
        if (threadId <= 0L) return emptyList()
        val addrs = LinkedHashSet<String>()
        runCatching {
            queryWithColumnFallback(
                uri = Telephony.Sms.CONTENT_URI,
                primaryProjection = arrayOf(Telephony.Sms.ADDRESS),
                fallbackProjection = null,
                selection = "${Telephony.Sms.THREAD_ID} = ?",
                selectionArgs = arrayOf(threadId.toString()),
                sortOrder = "${Telephony.Sms.DATE} DESC"
            )?.use { c ->
                val addrCol = c.getColumnIndex(Telephony.Sms.ADDRESS)
                while (c.moveToNext()) {
                    val addr = if (addrCol >= 0) c.getString(addrCol)?.trim().orEmpty() else ""
                    if (!PhoneAndSenderNormalizer.isPlaceholderSender(addr)) {
                        addrs.add(addr)
                    }
                }
            }
        }
        return addrs.toList()
    }

    private fun decodeMmsSubject(rawSubject: String?, subjectCharset: Int): String? {
        val trimmed = rawSubject?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.all { it.code <= 0xFF } && trimmed.any { it.code >= 0x80 }) {
            val charset = when {
                subjectCharset == 106 -> Charsets.UTF_8
                subjectCharset > 0 -> MmsPduCodec.charsetForMibEnum(subjectCharset)
                else -> Charsets.UTF_8
            }
            val bytes = trimmed.toByteArray(Charsets.ISO_8859_1)
            val decoded = String(bytes, charset).trim()
            if (decoded.isNotEmpty() && !decoded.contains('\uFFFD')) {
                return decoded
            }
        }
        return trimmed
    }

    private fun resolveMmsSenderAddress(
        explicitFrom: String,
        otherAddrs: List<String>,
        threadId: Long,
        threadAddressIndex: Map<Long, List<String>>,
        rbmSenderName: String?,
        isPendingNotification: Boolean
    ): String {
        if (!PhoneAndSenderNormalizer.isPlaceholderSender(explicitFrom)) {
            return explicitFrom
        }
        otherAddrs.firstOrNull { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }?.let { return it }
        if (threadId > 0L) {
            threadAddressIndex[threadId]
                ?.firstOrNull { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                ?.let { return it }
            lookupSmsThreadAddresses(threadId)
                .firstOrNull { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                ?.let { return it }
        }
        rbmSenderName?.trim()?.takeIf { !PhoneAndSenderNormalizer.isPlaceholderSender(it) }?.let { return it }
        return if (isPendingNotification) "MMS-GATEWAY" else "UNKNOWN"
    }

    private data class ReadAddressesOutcome(
        val fromAddress: String,
        val allAddresses: List<String>,
        val nonRecipientAddresses: List<String>,
        val recipientAddresses: List<String>
    )

    private fun readMmsAddressesDetailed(mmsId: Long): ReadAddressesOutcome {
        var fromAddress = ""
        val allAddresses = LinkedHashSet<String>()
        val nonRecipientAddresses = LinkedHashSet<String>()
        val recipientAddresses = LinkedHashSet<String>()
        val addrUri = Uri.parse("content://mms/$mmsId/addr")
        runCatching {
            queryWithColumnFallback(
                uri = addrUri,
                primaryProjection = arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE),
                fallbackProjection = null,
                selection = null,
                selectionArgs = null,
                sortOrder = null
            )?.use { c ->
                val addrCol = c.getColumnIndex(Telephony.Mms.Addr.ADDRESS)
                val typeCol = c.getColumnIndex(Telephony.Mms.Addr.TYPE)
                while (c.moveToNext()) {
                    val addr = if (addrCol >= 0) c.getString(addrCol)?.trim().orEmpty() else ""
                    val type = if (typeCol >= 0) c.getInt(typeCol) else 0
                    if (PhoneAndSenderNormalizer.isPlaceholderSender(addr)) continue
                    if (type == 137) {
                        fromAddress = addr
                    } else if (type == 151) {
                        recipientAddresses.add(addr)
                    } else {
                        nonRecipientAddresses.add(addr)
                    }
                    allAddresses.add(addr)
                }
            }
        }
        return ReadAddressesOutcome(
            fromAddress = fromAddress,
            allAddresses = allAddresses.toList(),
            nonRecipientAddresses = nonRecipientAddresses.toList(),
            recipientAddresses = recipientAddresses.toList()
        )
    }

    private data class ReadPartsOutcome(
        val bodyText: String,
        val parts: List<RawMmsPart>,
        val hasRcsPart: Boolean,
        val rbmSenderName: String? = null
    )

    private fun readPartTextContent(partId: Long, inlineText: String?, partCharset: Int): String? {
        val charset = if (partCharset > 0) MmsPduCodec.charsetForMibEnum(partCharset) else Charsets.UTF_8
        val resolvedInline = inlineText?.takeIf { it.isNotEmpty() }?.let { raw ->
            if (partCharset == 106 && raw.all { it.code <= 0xFF } && raw.any { it.code >= 0x80 }) {
                // Only undo Latin-1-wrapped UTF-8; real text like "Café" or "25°C" must not become "Caf\uFFFD".
                val redecoded = String(raw.toByteArray(Charsets.ISO_8859_1), charset)
                if (redecoded.contains('\uFFFD')) raw else redecoded
            } else {
                raw
            }
        }
        if (!resolvedInline.isNullOrEmpty()) return resolvedInline
        return runCatching {
            appContext.contentResolver.openInputStream(Uri.parse("content://mms/part/$partId"))
                ?.bufferedReader(charset)?.use { it.readText() }
        }.getOrNull()
    }

    private fun readMmsParts(mmsId: Long): ReadPartsOutcome {
        val partUri = Uri.parse("content://mms/part")
        val textParts = mutableListOf<String>()
        val mediaParts = mutableListOf<RawMmsPart>()
        var hasRcs = false
        var rbmSenderName: String? = null
        var idx = 0

        val primaryProjection = arrayOf(
            Telephony.Mms.Part._ID,
            Telephony.Mms.Part.CONTENT_TYPE,
            Telephony.Mms.Part.NAME,
            Telephony.Mms.Part.CONTENT_LOCATION,
            Telephony.Mms.Part.CONTENT_ID,
            Telephony.Mms.Part.TEXT,
            Telephony.Mms.Part.CHARSET
        )
        val fallbackProjection = arrayOf(
            Telephony.Mms.Part._ID,
            Telephony.Mms.Part.CONTENT_TYPE,
            Telephony.Mms.Part.NAME,
            Telephony.Mms.Part.CONTENT_LOCATION,
            Telephony.Mms.Part.CONTENT_ID,
            Telephony.Mms.Part.TEXT
        )

        runCatching {
            queryWithColumnFallback(
                uri = partUri,
                primaryProjection = primaryProjection,
                fallbackProjection = fallbackProjection,
                selection = "${Telephony.Mms.Part.MSG_ID} = ?",
                selectionArgs = arrayOf(mmsId.toString()),
                sortOrder = null
            )?.use { c ->
                val idCol = c.getColumnIndex(Telephony.Mms.Part._ID)
                val ctCol = c.getColumnIndex(Telephony.Mms.Part.CONTENT_TYPE)
                val nameCol = c.getColumnIndex(Telephony.Mms.Part.NAME)
                val clCol = c.getColumnIndex(Telephony.Mms.Part.CONTENT_LOCATION)
                val cidCol = c.getColumnIndex(Telephony.Mms.Part.CONTENT_ID)
                val textCol = c.getColumnIndex(Telephony.Mms.Part.TEXT)
                val charsetCol = c.getColumnIndex(Telephony.Mms.Part.CHARSET)

                while (c.moveToNext()) {
                    val partId = if (idCol >= 0) c.getLong(idCol) else continue
                    val ct = (if (ctCol >= 0) c.getString(ctCol) else null)?.trim()
                        ?.ifEmpty { "application/octet-stream" } ?: "application/octet-stream"
                    val baseCt = ct.substringBefore(';').trim()
                    if (ct.contains("rcs", ignoreCase = true) ||
                        ct.contains("gsma", ignoreCase = true) ||
                        RcsInteropCodec.isRbmJsonContentType(baseCt) ||
                        RcsInteropCodec.isGsmaFtHttpContentType(baseCt)
                    ) {
                        hasRcs = true
                    }
                    if (baseCt.equals("application/smil", ignoreCase = true)) continue

                    val name = (if (nameCol >= 0) c.getString(nameCol) else null)?.trim()
                        ?: (if (clCol >= 0) c.getString(clCol) else null)?.trim()
                    val cid = if (cidCol >= 0) c.getString(cidCol) else null
                    val inlineText = if (textCol >= 0) c.getString(textCol) else null
                    val partCharset = if (charsetCol >= 0 && !c.isNull(charsetCol)) c.getInt(charsetCol) else 0

                    if (baseCt.equals("text/plain", ignoreCase = true)) {
                        val resolvedText = readPartTextContent(partId, inlineText, partCharset)
                        if (!resolvedText.isNullOrBlank()) {
                            val rbmFromText = RcsInteropCodec.parseRbmPayload(resolvedText)
                            if (rbmFromText != null) {
                                hasRcs = true
                                if (rbmSenderName.isNullOrBlank()) rbmSenderName = rbmFromText.senderName
                                if (rbmFromText.summaryText.isNotBlank()) {
                                    textParts.add(rbmFromText.summaryText)
                                }
                                mediaParts.add(
                                    RawMmsPart(
                                        partIndex = idx++,
                                        contentType = RcsInteropCodec.MIME_RBM_CARD,
                                        fileName = name ?: "rbm_card.json",
                                        localFilePath = null,
                                        contentId = cid,
                                        sizeBytes = resolvedText.toByteArray(Charsets.UTF_8).size.toLong(),
                                        textContent = RcsInteropCodec.encodeRbmPayload(rbmFromText)
                                    )
                                )
                            } else {
                                textParts.add(resolvedText)
                            }
                        }
                    } else if (RcsInteropCodec.isRbmJsonContentType(baseCt)) {
                        val rawJson = readPartTextContent(partId, inlineText, partCharset)
                        val parsedRbm = rawJson?.let { RcsInteropCodec.parseRbmPayload(it) }
                        if (parsedRbm != null) {
                            hasRcs = true
                            if (rbmSenderName.isNullOrBlank()) rbmSenderName = parsedRbm.senderName
                            if (parsedRbm.summaryText.isNotBlank()) {
                                textParts.add(parsedRbm.summaryText)
                            }
                            mediaParts.add(
                                RawMmsPart(
                                    partIndex = idx++,
                                    contentType = RcsInteropCodec.MIME_RBM_CARD,
                                    fileName = name ?: "rbm_card.json",
                                    localFilePath = null,
                                    contentId = cid,
                                    sizeBytes = rawJson.toByteArray(Charsets.UTF_8).size.toLong(),
                                    textContent = RcsInteropCodec.encodeRbmPayload(parsedRbm)
                                )
                            )
                        } else {
                            val savedFile = copyPartStreamToMediaDir(partId, ct, name)
                            mediaParts.add(
                                RawMmsPart(
                                    partIndex = idx++,
                                    contentType = ct,
                                    fileName = name ?: savedFile?.name,
                                    localFilePath = savedFile?.absolutePath,
                                    contentId = cid,
                                    sizeBytes = savedFile?.length() ?: rawJson?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L,
                                    textContent = rawJson
                                )
                            )
                        }
                    } else if (RcsInteropCodec.isGsmaFtHttpContentType(baseCt)) {
                        val rawXml = readPartTextContent(partId, inlineText, partCharset)
                        val ftInfo = rawXml?.let { RcsInteropCodec.parseGsmaFtHttpXml(it) }
                        hasRcs = true
                        if (ftInfo != null) {
                            if (ftInfo.summaryText.isNotBlank()) {
                                textParts.add(ftInfo.summaryText)
                            }
                            mediaParts.add(
                                RawMmsPart(
                                    partIndex = idx++,
                                    contentType = RcsInteropCodec.MIME_RCS_FT_HTTP,
                                    fileName = ftInfo.fileName ?: name ?: "rcs_file.xml",
                                    localFilePath = null,
                                    contentId = cid,
                                    sizeBytes = ftInfo.fileSizeBytes,
                                    textContent = rawXml
                                )
                            )
                        } else {
                            val savedFile = copyPartStreamToMediaDir(partId, ct, name)
                            mediaParts.add(
                                RawMmsPart(
                                    partIndex = idx++,
                                    contentType = ct,
                                    fileName = name ?: savedFile?.name,
                                    localFilePath = savedFile?.absolutePath,
                                    contentId = cid,
                                    sizeBytes = savedFile?.length() ?: 0L,
                                    textContent = rawXml
                                )
                            )
                        }
                    } else if (baseCt.equals("text/html", ignoreCase = true)) {
                        val rawHtml = readPartTextContent(partId, inlineText, partCharset)
                        val stripped = rawHtml?.let { RcsInteropCodec.stripHtmlOffline(it) }.orEmpty()
                        if (stripped.isNotBlank()) {
                            textParts.add(stripped)
                        }
                    } else if (
                        baseCt.equals("application/octet-stream", ignoreCase = true) ||
                        name?.endsWith(".json", ignoreCase = true) == true ||
                        name?.endsWith(".xml", ignoreCase = true) == true
                    ) {
                        val peekedText = readPartTextContent(partId, inlineText, partCharset)
                            ?.takeIf { it.length <= 262_144 }
                        val trimmedPeek = peekedText?.trimStart().orEmpty()
                        val parsedRbm = if (trimmedPeek.startsWith("{")) {
                            RcsInteropCodec.parseRbmPayload(peekedText!!)
                        } else null
                        val parsedFt = if (parsedRbm == null && trimmedPeek.startsWith("<")) {
                            RcsInteropCodec.parseGsmaFtHttpXml(peekedText!!)
                        } else null

                        when {
                            parsedRbm != null -> {
                                hasRcs = true
                                if (rbmSenderName.isNullOrBlank()) rbmSenderName = parsedRbm.senderName
                                if (parsedRbm.summaryText.isNotBlank()) {
                                    textParts.add(parsedRbm.summaryText)
                                }
                                mediaParts.add(
                                    RawMmsPart(
                                        partIndex = idx++,
                                        contentType = RcsInteropCodec.MIME_RBM_CARD,
                                        fileName = name ?: "rbm_card.json",
                                        localFilePath = null,
                                        contentId = cid,
                                        sizeBytes = peekedText!!.toByteArray(Charsets.UTF_8).size.toLong(),
                                        textContent = RcsInteropCodec.encodeRbmPayload(parsedRbm)
                                    )
                                )
                            }
                            parsedFt != null -> {
                                hasRcs = true
                                if (parsedFt.summaryText.isNotBlank()) {
                                    textParts.add(parsedFt.summaryText)
                                }
                                mediaParts.add(
                                    RawMmsPart(
                                        partIndex = idx++,
                                        contentType = RcsInteropCodec.MIME_RCS_FT_HTTP,
                                        fileName = parsedFt.fileName ?: name ?: "rcs_file.xml",
                                        localFilePath = null,
                                        contentId = cid,
                                        sizeBytes = parsedFt.fileSizeBytes,
                                        textContent = peekedText
                                    )
                                )
                            }
                            else -> {
                                val savedFile = copyPartStreamToMediaDir(partId, ct, name)
                                val textPreview = if (ct.contains("vcard", ignoreCase = true) && savedFile != null) {
                                    runCatching { savedFile.readText(Charsets.UTF_8) }.getOrNull()
                                } else null
                                mediaParts.add(
                                    RawMmsPart(
                                        partIndex = idx++,
                                        contentType = ct,
                                        fileName = name ?: savedFile?.name,
                                        localFilePath = savedFile?.absolutePath,
                                        contentId = cid,
                                        sizeBytes = savedFile?.length() ?: 0L,
                                        textContent = textPreview
                                    )
                                )
                            }
                        }
                    } else {
                        val savedFile = copyPartStreamToMediaDir(partId, ct, name)
                        val textPreview = if (ct.contains("vcard", ignoreCase = true) && savedFile != null) {
                            runCatching { savedFile.readText(Charsets.UTF_8) }.getOrNull()
                        } else null
                        mediaParts.add(
                            RawMmsPart(
                                partIndex = idx++,
                                contentType = ct,
                                fileName = name ?: savedFile?.name,
                                localFilePath = savedFile?.absolutePath,
                                contentId = cid,
                                sizeBytes = savedFile?.length() ?: 0L,
                                textContent = textPreview
                            )
                        )
                    }
                }
            }
        }
        return ReadPartsOutcome(
            bodyText = textParts.joinToString("\n").trim(),
            parts = mediaParts,
            hasRcsPart = hasRcs,
            rbmSenderName = rbmSenderName
        )
    }

    private fun copyPartStreamToMediaDir(partId: Long, contentType: String, fileName: String?): File? {
        val mediaDir = getMmsMediaDir()
        val safeName = fileName?.let { sanitizeFileName(it, "part") }
        val safeExt = extensionForMime(contentType, safeName)
        val destFile = File(mediaDir, "sys_part_${partId}_${System.currentTimeMillis()}.$safeExt")
        return try {
            val stream = appContext.contentResolver.openInputStream(Uri.parse("content://mms/part/$partId"))
                ?: return null
            stream.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (destFile.length() <= 0L) {
                destFile.delete()
                null
            } else {
                destFile
            }
        } catch (_: Throwable) {
            runCatching { destFile.delete() }
            null
        }
    }

    /**
     * Share-target guard. A URI handed to the exported share activity is opened with TRAISms' own privileges, so
     * it must not point at our private data (our FileProvider authorities, or files in app-private storage such
     * as the database, encrypted settings, MMS media or cached exports); otherwise any app could get those
     * files staged into an MMS draft and sent with one tap.
     */
    fun isSafeIncomingShareUri(uri: Uri): Boolean {
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_CONTENT -> {
                // "0@authority" (user-id prefix) resolves to the same provider; compare the real authority.
                val authority = uri.authority.orEmpty().substringAfterLast('@')
                val pkg = appContext.packageName
                authority != pkg && !authority.startsWith("$pkg.")
            }
            ContentResolver.SCHEME_FILE -> {
                val target = uri.path?.let { path -> runCatching { File(path).canonicalPath }.getOrNull() }
                    ?: return false
                val privateRoots = listOfNotNull(
                    appContext.applicationInfo?.dataDir?.let { File(it) },
                    appContext.filesDir,
                    appContext.noBackupFilesDir,
                    appContext.cacheDir,
                    appContext.codeCacheDir
                ).mapNotNull { root -> runCatching { root.canonicalPath }.getOrNull() }
                privateRoots.none { root -> target == root || target.startsWith("$root${File.separator}") }
            }
            else -> false
        }
    }

    fun getMmsMediaDir(): File = File(appContext.noBackupFilesDir, "mms_media").apply { mkdirs() }

    fun getMmsPduCacheDir(): File = File(appContext.cacheDir, "mms_pdu").apply { mkdirs() }

    fun getMmsShareDir(): File = File(appContext.filesDir, "mms_share").apply { mkdirs() }

    fun buildFileProviderUri(file: File): Uri {
        return FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.mmsfileprovider",
            file
        )
    }

    fun buildExternalShareUri(file: File): Uri {
        val shareDir = getMmsShareDir()
        val targetFile = if (file.canonicalFile.parentFile == shareDir.canonicalFile) {
            file
        } else {
            val safeName = sanitizeFileName(file.name, "attachment_${System.currentTimeMillis()}.bin")
            val copied = File(shareDir, safeName)
            try {
                file.inputStream().use { input ->
                    copied.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                copied
            } catch (e: Throwable) {
                runCatching { copied.delete() }
                throw e
            }
        }
        return buildFileProviderUri(targetFile)
    }

    fun sanitizeFileName(rawName: String?, fallback: String): String {
        val safeFallback = fallback.trim().ifEmpty { "attachment" }.take(120)
        if (rawName.isNullOrBlank()) return safeFallback
        val cleanedRaw = rawName.replace('\u0000', ' ')
        val lastSegment = cleanedRaw
            .split('/', '\\')
            .lastOrNull { it.isNotBlank() }
            ?.trim()
            ?: return safeFallback

        val filtered = buildString(lastSegment.length) {
            for (ch in lastSegment) {
                if (ch.code < 0x20 || ch.code == 0x7F) continue
                if (ch in charArrayOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')) {
                    append('_')
                } else {
                    append(ch)
                }
            }
        }.trim().trimStart('.').trim()

        if (filtered.isEmpty() || filtered == "." || filtered == ".." || filtered.all { it == '.' }) {
            return safeFallback
        }
        if (filtered.length <= 120) return filtered

        val dotIdx = filtered.lastIndexOf('.')
        if (dotIdx > 0) {
            val extWithDot = filtered.substring(dotIdx)
            if (extWithDot.length in 2..11 && 120 - extWithDot.length >= 1) {
                return filtered.substring(0, 120 - extWithDot.length) + extWithDot
            }
        }
        return filtered.substring(0, 120)
    }

    fun stageLocalAttachmentFromUri(
        sourceUri: Uri,
        fallbackMime: String,
        fallbackName: String
    ): Result<PendingMmsAttachment> {
        return runCatching {
            val resolver = appContext.contentResolver
            val rawMime = resolver.getType(sourceUri)?.trim()?.takeIf { it.isNotEmpty() }
            var rawDisplayName = fallbackName
            resolver.query(sourceUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { rawDisplayName = it }
                }
            }
            if (rawDisplayName == fallbackName) {
                sourceUri.lastPathSegment?.substringAfterLast('/')?.trim()?.takeIf { it.contains('.') }?.let {
                    rawDisplayName = it
                }
            }
            val displayName = sanitizeFileName(rawDisplayName, sanitizeFileName(fallbackName, "attachment"))
            val inferredMime = inferMimeFromFileName(displayName)
            val detectedMime = when {
                rawMime == null -> inferredMime ?: fallbackMime
                rawMime.equals("application/octet-stream", ignoreCase = true) -> inferredMime ?: rawMime
                rawMime.equals("image/jpg", ignoreCase = true) -> "image/jpeg"
                else -> rawMime
            }

            val mediaDir = getMmsMediaDir()
            val ext = extensionForMime(detectedMime, displayName)
            val destFile = File(mediaDir, "att_${UUID.randomUUID()}.$ext")
            try {
                resolver.openInputStream(sourceUri)?.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Unable to read selected attachment.")
            } catch (e: Throwable) {
                runCatching { destFile.delete() }
                throw e
            }

            val sizeBytes = destFile.length()
            if (sizeBytes <= 0L) {
                destFile.delete()
                throw IllegalStateException("Selected attachment is empty.")
            }

            val textContent = if (detectedMime.contains("vcard", ignoreCase = true) ||
                detectedMime.substringBefore(';').trim().equals("text/plain", ignoreCase = true)
            ) {
                runCatching { destFile.readText(Charsets.UTF_8) }.getOrNull()
            } else null

            PendingMmsAttachment(
                uri = buildFileProviderUriIfCacheable(destFile),
                contentType = detectedMime,
                fileName = displayName,
                localFilePath = destFile.absolutePath,
                sizeBytes = sizeBytes,
                textContent = textContent
            )
        }
    }

    fun saveAttachmentToUri(
        attachment: MmsAttachmentEntity,
        destinationUri: Uri
    ): Result<Long> {
        return runCatching {
            val resolver = appContext.contentResolver
            val rawPath = attachment.localFilePath?.trim()?.takeIf { it.isNotEmpty() }
            val localFile = rawPath
                ?.takeUnless { it.startsWith("content://", ignoreCase = true) }
                ?.let(::File)
                ?.takeIf { it.exists() && it.isFile && it.canRead() && it.length() > 0L }
            val contentUriSource = rawPath
                ?.takeIf { it.startsWith("content://", ignoreCase = true) }
                ?.let(Uri::parse)
            val textFallbackBytes = attachment.textContent
                ?.takeIf { it.isNotEmpty() }
                ?.toByteArray(Charsets.UTF_8)

            // Open and validate readable source stream BEFORE opening/truncating destinationUri
            val sourceStream = when {
                localFile != null -> localFile.inputStream()
                contentUriSource != null -> resolver.openInputStream(contentUriSource)
                    ?: throw IllegalStateException("Unable to open attachment content URI.")
                textFallbackBytes != null -> ByteArrayInputStream(textFallbackBytes)
                else -> throw IllegalStateException("Attachment file is unavailable on device.")
            }

            var totalBytes = 0L
            sourceStream.use { input ->
                val output = resolver.openOutputStream(destinationUri, "w")
                    ?: resolver.openOutputStream(destinationUri)
                    ?: throw IllegalStateException("Unable to open destination file for writing.")
                output.use { out ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        totalBytes += read
                    }
                    out.flush()
                }
            }
            if (totalBytes <= 0L) {
                throw IllegalStateException("Saved attachment is empty.")
            }
            totalBytes
        }
    }

    fun resolveMmsMaxMessageSizeBytes(subscriptionId: Int = -1): Int {
        val effectiveSubId = resolveEffectiveSubscriptionId(subscriptionId)
        val carrierConfigSize = runCatching {
            val ccm = appContext.getSystemService(CarrierConfigManager::class.java)
            @Suppress("MissingPermission")
            val bundle = if (effectiveSubId > 0) ccm?.getConfigForSubId(effectiveSubId) else ccm?.config
            bundle?.getInt(CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT, 0) ?: 0
        }.getOrDefault(0)
        if (carrierConfigSize > 0) {
            return carrierConfigSize.coerceAtLeast(65_536)
        }
        val smsManagerSize = runCatching {
            resolveSmsManager(subscriptionId)?.carrierConfigValues
                ?.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 0)
                ?: 0
        }.getOrDefault(0)
        if (smsManagerSize > 0) {
            return smsManagerSize.coerceAtLeast(65_536)
        }
        return DEFAULT_MMS_MAX_MESSAGE_SIZE_BYTES
    }

    fun prepareOutgoingMmsAttachments(
        attachments: List<PendingMmsAttachment>,
        subscriptionId: Int = -1
    ): List<PendingMmsAttachment> {
        if (attachments.isEmpty()) return emptyList()

        val stagedList = attachments.map { att ->
            val hasReadableLocal = !att.localFilePath.isNullOrBlank() && File(att.localFilePath).let {
                it.exists() && it.isFile && it.length() > 0L
            }
            val resolvedAtt = if (!hasReadableLocal && att.uri != null) {
                stageLocalAttachmentFromUri(att.uri, att.contentType, att.fileName).getOrNull() ?: att
            } else {
                att
            }
            val inferred = if (resolvedAtt.contentType.equals("application/octet-stream", ignoreCase = true)) {
                inferMimeFromFileName(resolvedAtt.fileName) ?: resolvedAtt.contentType
            } else {
                resolvedAtt.contentType
            }
            val normalizedMime = if (inferred.equals("image/jpg", ignoreCase = true)) "image/jpeg" else inferred
            resolvedAtt.copy(
                contentType = normalizedMime,
                fileName = sanitizeFileName(resolvedAtt.fileName, "attachment")
            )
        }

        val maxMmsBytes = resolveMmsMaxMessageSizeBytes(subscriptionId)
        val totalMediaBudget = (maxMmsBytes - MMS_PDU_OVERHEAD_RESERVE_BYTES).coerceAtLeast(32_768)

        val imageFlags = stagedList.map(::isImageAttachment)
        val imageCount = imageFlags.count { it }
        if (imageCount == 0) {
            return stagedList
        }

        val nonImageBytes = stagedList.zip(imageFlags).sumOf { (att, isImg) ->
            if (isImg) 0L else resolveAttachmentByteSize(att)
        }
        val remainingImageBudget = (totalMediaBudget.toLong() - nonImageBytes)
            .coerceAtLeast(imageCount.toLong() * MIN_PER_IMAGE_BUDGET_BYTES)
        val perImageBudget = (remainingImageBudget / imageCount.toLong())
            .coerceAtLeast(MIN_PER_IMAGE_BUDGET_BYTES.toLong())
            .toInt()

        return stagedList.mapIndexed { idx, att ->
            if (!imageFlags[idx]) att else optimizeImageAttachment(att, perImageBudget)
        }
    }

    private fun resolveAttachmentByteSize(att: PendingMmsAttachment): Long {
        val localLen = att.localFilePath?.let(::File)?.takeIf { it.exists() }?.length() ?: 0L
        if (localLen > 0L) return localLen
        if (att.textContent != null) return att.textContent.toByteArray(Charsets.UTF_8).size.toLong()
        return att.sizeBytes.coerceAtLeast(0L)
    }

    private fun isImageAttachment(att: PendingMmsAttachment): Boolean {
        val mime = att.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (mime.startsWith("image/")) return true
        return inferMimeFromFileName(att.fileName)?.startsWith("image/") == true
    }

    private fun optimizeImageAttachment(
        att: PendingMmsAttachment,
        perImageBudgetBytes: Int
    ): PendingMmsAttachment {
        val file = att.localFilePath?.takeIf { it.isNotBlank() }?.let(::File)
            ?.takeIf { it.exists() && it.isFile && it.length() > 0L }
            ?: return att

        val cleanMime = att.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val exifOrientation = readExifOrientation(file)
        val needsExifTransform = exifOrientation != ExifInterface.ORIENTATION_NORMAL &&
            exifOrientation != ExifInterface.ORIENTATION_UNDEFINED
        val isCanonicalPassthrough = cleanMime == "image/jpeg" ||
            cleanMime == "image/png" ||
            cleanMime == "image/gif"
        val isOversized = file.length() > perImageBudgetBytes.toLong()

        if (isCanonicalPassthrough && !isOversized && !needsExifTransform) {
            return att
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return att
        }

        val targetMaxDim = if (perImageBudgetBytes <= 120_000) 1280 else 1600
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > targetMaxDim * 2 ||
            bounds.outHeight / sampleSize > targetMaxDim * 2
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath, decodeOpts) }.getOrNull()
            ?: return att

        var working = applyExifTransform(decoded, exifOrientation)
        if (working !== decoded) {
            decoded.recycle()
        }

        if (working.width > targetMaxDim || working.height > targetMaxDim) {
            val scale = minOf(
                targetMaxDim.toFloat() / working.width.toFloat(),
                targetMaxDim.toFloat() / working.height.toFloat()
            )
            if (scale < 0.99f) {
                val scaled = Bitmap.createScaledBitmap(
                    working,
                    (working.width * scale).toInt().coerceAtLeast(1),
                    (working.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }
        }

        var compressedBytes: ByteArray? = null
        val primaryQualities = intArrayOf(88, 78, 68, 56, 44, 32)
        val fallbackQualities = intArrayOf(78, 64, 48, 32)

        for (round in 0..4) {
            val qualities = if (round == 0) primaryQualities else fallbackQualities
            for (q in qualities) {
                val baos = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, q, baos)
                val candidate = baos.toByteArray()
                compressedBytes = candidate
                if (candidate.size <= perImageBudgetBytes) {
                    break
                }
            }
            val current = compressedBytes
            if (current != null && current.size <= perImageBudgetBytes) {
                break
            }
            if (working.width <= 120 || working.height <= 120) {
                break
            }
            val nextW = (working.width * 0.75f).toInt().coerceAtLeast(1)
            val nextH = (working.height * 0.75f).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(working, nextW, nextH, true)
            if (scaled !== working) {
                working.recycle()
                working = scaled
            }
        }
        working.recycle()

        val finalBytes = compressedBytes ?: return att
        val outFile = File(getMmsShareDir(), "opt_${UUID.randomUUID().toString().take(12)}.jpg")
        val wrote = runCatching {
            outFile.writeBytes(finalBytes)
            true
        }.getOrDefault(false)
        if (!wrote || outFile.length() <= 0L) {
            runCatching { outFile.delete() }
            return att
        }

        val baseName = sanitizeFileName(att.fileName, "photo")
            .substringBeforeLast('.')
            .trim('.', '_')
            .ifEmpty { "photo" }
            .take(56)
        return att.copy(
            uri = null,
            contentType = "image/jpeg",
            fileName = "$baseName.jpg",
            localFilePath = outFile.absolutePath,
            sizeBytes = finalBytes.size.toLong()
        )
    }

    private fun readExifOrientation(file: File): Int {
        return runCatching {
            file.inputStream().use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyExifTransform(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun inferMimeFromFileName(fileName: String?): String? {
        val ext = fileName?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotEmpty() && SAFE_EXT_REGEX.matches(it) }
            ?: return null
        return FALLBACK_EXT_TO_MIME[ext]
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    fun stageTextAttachment(
        contentType: String,
        fileName: String,
        content: String
    ): Result<PendingMmsAttachment> {
        return runCatching {
            val mediaDir = getMmsMediaDir()
            val safeName = sanitizeFileName(fileName, "text_attachment.txt")
            val ext = extensionForMime(contentType, safeName)
            val destFile = File(mediaDir, "att_${UUID.randomUUID()}.$ext")
            val bytes = content.toByteArray(Charsets.UTF_8)
            try {
                destFile.writeBytes(bytes)
            } catch (e: Throwable) {
                runCatching { destFile.delete() }
                throw e
            }
            PendingMmsAttachment(
                uri = null,
                contentType = contentType,
                fileName = safeName,
                localFilePath = destFile.absolutePath,
                sizeBytes = bytes.size.toLong(),
                textContent = content
            )
        }
    }

    fun persistMmsPartBytes(
        partIndex: Int,
        contentType: String,
        fileName: String?,
        bytes: ByteArray
    ): File? {
        val mediaDir = getMmsMediaDir()
        val safeName = fileName?.let { sanitizeFileName(it, "part_$partIndex") }
        val ext = extensionForMime(contentType, safeName)
        val destFile = File(mediaDir, "mms_${System.currentTimeMillis()}_${partIndex}_${UUID.randomUUID().toString().take(6)}.$ext")
        return try {
            destFile.writeBytes(bytes)
            destFile
        } catch (_: Throwable) {
            runCatching { destFile.delete() }
            null
        }
    }

    private fun buildFileProviderUriIfCacheable(file: File): Uri? {
        return runCatching { Uri.fromFile(file) }.getOrNull()
    }

    private fun extensionForMime(mime: String, fileName: String?): String {
        val safeName = fileName?.let { sanitizeFileName(it, "") }
        val fromName = safeName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
            ?.takeIf { SAFE_EXT_REGEX.matches(it) }
        if (fromName != null) return fromName
        return when (mime.substringBefore(';').trim().lowercase(Locale.ROOT)) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/3gpp" -> "3gp"
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/aac" -> "aac"
            "audio/amr" -> "amr"
            "audio/ogg" -> "ogg"
            "text/x-vcard", "text/vcard" -> "vcf"
            "text/plain" -> "txt"
            "application/pdf" -> "pdf"
            else -> "bin"
        }
    }

    /**
     * The id of an SMS already in the phone's SMS store with exactly this address, text, time and direction, or null.
     * Used by restore so a retried restore (after an interruption) doesn't add every message to the store again.
     */
    fun findSystemSmsId(address: String, body: String, timestampMillis: Long, isIncoming: Boolean): Long? {
        if (!isDefaultSmsApp()) return null
        return runCatching {
            val typeClause = if (isIncoming) {
                "${Telephony.Sms.TYPE} = ${Telephony.Sms.MESSAGE_TYPE_INBOX}"
            } else {
                "${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_INBOX}"
            }
            appContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms.DATE} = ? AND ${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.BODY} = ? AND $typeClause",
                arrayOf(timestampMillis.toString(), address, body),
                null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
        }.getOrNull()
    }

    fun insertIntoSystemProvider(
        address: String,
        body: String,
        timestampMillis: Long,
        isIncoming: Boolean,
        isRead: Boolean,
        subscriptionId: Int = -1,
        outgoingType: Int = Telephony.Sms.MESSAGE_TYPE_SENT,
        dateSentMillis: Long? = null
    ): Long? {
        if (!isDefaultSmsApp()) return null
        return runCatching {
            // The provider derives TYPE from the URI, so a not-yet-sent SMS must go to the Outbox URI.
            val targetUri = when {
                isIncoming -> Telephony.Sms.Inbox.CONTENT_URI
                outgoingType == Telephony.Sms.MESSAGE_TYPE_OUTBOX -> Telephony.Sms.Outbox.CONTENT_URI
                else -> Telephony.Sms.Sent.CONTENT_URI
            }
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, timestampMillis)
                if (isIncoming) {
                    runCatching { put(Telephony.Sms.DATE_SENT, dateSentMillis ?: timestampMillis) }
                }
                if (subscriptionId >= 0) {
                    runCatching { put("sub_id", subscriptionId) }
                }
                put(Telephony.Sms.READ, if (isRead) 1 else 0)
                put(Telephony.Sms.SEEN, 1)
                put(
                    Telephony.Sms.TYPE,
                    if (isIncoming) Telephony.Sms.MESSAGE_TYPE_INBOX else outgoingType
                )
            }
            val insertedUri: Uri? = appContext.contentResolver.insert(targetUri, values)
            insertedUri?.lastPathSegment?.toLongOrNull()
        }.getOrNull()
    }

    /**
     * Moves an outgoing provider SMS between Outbox, Sent and Failed so other SMS apps (and a re-import after
     * reinstall) see the real outcome instead of every attempt looking sent.
     */
    fun updateSystemSmsType(systemSmsId: Long, type: Int) {
        if (!isDefaultSmsApp()) return
        runCatching {
            val values = ContentValues().apply { put(Telephony.Sms.TYPE, type) }
            appContext.contentResolver.update(
                Telephony.Sms.CONTENT_URI,
                values,
                "${Telephony.Sms._ID} = ?",
                arrayOf(systemSmsId.toString())
            )
        }
    }

    fun insertMmsIntoSystemProvider(
        fromAddress: String,
        toAddresses: List<String>,
        subject: String?,
        body: String,
        parts: List<MmsPart> = emptyList(),
        timestampMillis: Long,
        isIncoming: Boolean,
        isRead: Boolean,
        transactionId: String? = null,
        messageBox: Int? = null
    ): Long? {
        if (!isDefaultSmsApp()) return null
        return runCatching {
            val effectiveBox = messageBox ?: if (isIncoming) {
                Telephony.Mms.MESSAGE_BOX_INBOX
            } else {
                Telephony.Mms.MESSAGE_BOX_SENT
            }
            val targetUri = when (effectiveBox) {
                Telephony.Mms.MESSAGE_BOX_INBOX -> Telephony.Mms.Inbox.CONTENT_URI
                Telephony.Mms.MESSAGE_BOX_SENT -> Telephony.Mms.Sent.CONTENT_URI
                Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Mms.Outbox.CONTENT_URI
                Telephony.Mms.MESSAGE_BOX_DRAFTS -> Telephony.Mms.Draft.CONTENT_URI
                else -> Telephony.Mms.CONTENT_URI
            }
            val values = ContentValues().apply {
                put(Telephony.Mms.DATE, timestampMillis / 1000L)
                put(Telephony.Mms.READ, if (isRead) 1 else 0)
                put(Telephony.Mms.SEEN, 1)
                put(Telephony.Mms.MESSAGE_BOX, effectiveBox)
                put(Telephony.Mms.MESSAGE_TYPE, if (isIncoming) 132 else 128)
                put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
                subject?.takeIf { it.isNotBlank() }?.let { put(Telephony.Mms.SUBJECT, it) }
                transactionId?.takeIf { it.isNotBlank() }?.let { put(Telephony.Mms.TRANSACTION_ID, it) }
                // Unlike SMS, the MMS provider doesn't derive a conversation from the addr rows: without THREAD_ID
                // every MMS written here is missing from other SMS apps' conversations (e.g. after switching back).
                val threadAddresses = (
                    if (!isIncoming) toAddresses
                    else if (toAddresses.size <= 1) listOf(fromAddress)
                    else listOf(fromAddress) + toAddresses
                    )
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it != "insert-address-token" && !PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                    .toSet()
                if (threadAddresses.isNotEmpty()) {
                    runCatching { Telephony.Threads.getOrCreateThreadId(appContext, threadAddresses) }
                        .getOrNull()
                        ?.let { put(Telephony.Mms.THREAD_ID, it) }
                }
            }
            val mmsUri = appContext.contentResolver.insert(targetUri, values) ?: return null
            val mmsId = mmsUri.lastPathSegment?.toLongOrNull() ?: return null

            val addrUri = Uri.parse("content://mms/$mmsId/addr")
            val fromVals = ContentValues().apply {
                put(Telephony.Mms.Addr.ADDRESS, fromAddress.ifBlank { "insert-address-token" })
                put(Telephony.Mms.Addr.TYPE, 137)
                put(Telephony.Mms.Addr.CHARSET, 106)
            }
            appContext.contentResolver.insert(addrUri, fromVals)

            toAddresses.filter { it.isNotBlank() }.forEach { dest ->
                val toVals = ContentValues().apply {
                    put(Telephony.Mms.Addr.ADDRESS, dest)
                    put(Telephony.Mms.Addr.TYPE, 151)
                    put(Telephony.Mms.Addr.CHARSET, 106)
                }
                appContext.contentResolver.insert(addrUri, toVals)
            }

            val partUri = Uri.parse("content://mms/$mmsId/part")
            if (body.isNotBlank()) {
                val textVals = ContentValues().apply {
                    put(Telephony.Mms.Part.CONTENT_TYPE, "text/plain")
                    put(Telephony.Mms.Part.CHARSET, 106)
                    put(Telephony.Mms.Part.NAME, "body.txt")
                    put(Telephony.Mms.Part.TEXT, body)
                }
                appContext.contentResolver.insert(partUri, textVals)
            }

            for ((idx, part) in parts.withIndex()) {
                val baseContentType = part.contentType.substringBefore(';').trim()
                if (baseContentType.equals("application/smil", ignoreCase = true) ||
                    baseContentType.equals("text/plain", ignoreCase = true)
                ) continue
                val pVals = ContentValues().apply {
                    put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                    put(Telephony.Mms.Part.NAME, part.fileName ?: "part_$idx")
                    part.contentLocation?.let { put(Telephony.Mms.Part.CONTENT_LOCATION, it) }
                    part.contentId?.let { put(Telephony.Mms.Part.CONTENT_ID, it) }
                }
                val insertedPartUri = appContext.contentResolver.insert(partUri, pVals)
                if (insertedPartUri != null && part.data.isNotEmpty()) {
                    appContext.contentResolver.openOutputStream(insertedPartUri)?.use { out ->
                        out.write(part.data)
                    }
                }
            }
            mmsId
        }.getOrNull()
    }

    fun updateSystemMmsBox(systemMmsId: Long, targetBox: Int) {
        if (systemMmsId <= 0L || !isDefaultSmsApp()) return
        runCatching {
            val values = ContentValues().apply {
                put(Telephony.Mms.MESSAGE_BOX, targetBox)
            }
            appContext.contentResolver.update(
                Telephony.Mms.CONTENT_URI,
                values,
                "${Telephony.Mms._ID} = ?",
                arrayOf(systemMmsId.toString())
            )
        }
    }

    fun deleteSendPduFilesForMessage(messageId: Long) {
        if (messageId <= 0L) return
        val prefix = "send_req_${messageId}_"
        runCatching {
            getMmsPduCacheDir().listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".pdu")) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun markSystemMessagesRead(systemIds: List<Long>) {
        if (!isDefaultSmsApp() || systemIds.isEmpty()) return
        runCatching {
            val values = ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            }
            for (chunk in systemIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                appContext.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms._ID} IN ($placeholders)",
                    args
                )
            }
        }
    }

    fun markSystemMmsRead(systemMmsIds: List<Long>) {
        if (!isDefaultSmsApp() || systemMmsIds.isEmpty()) return
        runCatching {
            val values = ContentValues().apply {
                put(Telephony.Mms.READ, 1)
                put(Telephony.Mms.SEEN, 1)
            }
            for (chunk in systemMmsIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                appContext.contentResolver.update(
                    Telephony.Mms.CONTENT_URI,
                    values,
                    "${Telephony.Mms._ID} IN ($placeholders)",
                    args
                )
            }
        }
    }

    fun markSingleMessageAsRead(message: SmsMessageEntity) {
        if (!isDefaultSmsApp()) return
        runCatching {
            val sysSmsId = message.systemSmsId
            if (sysSmsId != null) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.READ, 1)
                    put(Telephony.Sms.SEEN, 1)
                }
                val updated = appContext.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms._ID} = ?",
                    arrayOf(sysSmsId.toString())
                )
                if (updated > 0) return@runCatching
            }
            val sysMmsId = message.systemMmsId
            if (sysMmsId != null) {
                val values = ContentValues().apply {
                    put(Telephony.Mms.READ, 1)
                    put(Telephony.Mms.SEEN, 1)
                }
                appContext.contentResolver.update(
                    Telephony.Mms.CONTENT_URI,
                    values,
                    "${Telephony.Mms._ID} = ?",
                    arrayOf(sysMmsId.toString())
                )
                return@runCatching
            }
            if (!message.transportType.equals("MMS", ignoreCase = true) && message.rawAddress.isNotBlank()) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.READ, 1)
                    put(Telephony.Sms.SEEN, 1)
                }
                appContext.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.DATE} = ?",
                    arrayOf(message.rawAddress, message.timestampMillis.toString())
                )
            }
        }
    }

    fun markSystemMessagesUnread(systemIds: List<Long>) {
        if (!isDefaultSmsApp() || systemIds.isEmpty()) return
        runCatching {
            val values = ContentValues().apply {
                put(Telephony.Sms.READ, 0)
                put(Telephony.Sms.SEEN, 0)
            }
            for (chunk in systemIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                appContext.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms._ID} IN ($placeholders)",
                    args
                )
            }
        }
    }

    fun markSystemMmsUnread(systemMmsIds: List<Long>) {
        if (!isDefaultSmsApp() || systemMmsIds.isEmpty()) return
        runCatching {
            val values = ContentValues().apply {
                put(Telephony.Mms.READ, 0)
                put(Telephony.Mms.SEEN, 0)
            }
            for (chunk in systemMmsIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                appContext.contentResolver.update(
                    Telephony.Mms.CONTENT_URI,
                    values,
                    "${Telephony.Mms._ID} IN ($placeholders)",
                    args
                )
            }
        }
    }

    fun markSingleMessageAsUnread(message: SmsMessageEntity) {
        if (!isDefaultSmsApp() || !message.isIncoming) return
        runCatching {
            val sysSmsId = message.systemSmsId
            if (sysSmsId != null) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.READ, 0)
                    put(Telephony.Sms.SEEN, 0)
                }
                val updated = appContext.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms._ID} = ?",
                    arrayOf(sysSmsId.toString())
                )
                if (updated > 0) return@runCatching
            }
            val sysMmsId = message.systemMmsId
            if (sysMmsId != null) {
                val values = ContentValues().apply {
                    put(Telephony.Mms.READ, 0)
                    put(Telephony.Mms.SEEN, 0)
                }
                appContext.contentResolver.update(
                    Telephony.Mms.CONTENT_URI,
                    values,
                    "${Telephony.Mms._ID} = ?",
                    arrayOf(sysMmsId.toString())
                )
                return@runCatching
            }
            if (!message.transportType.equals("MMS", ignoreCase = true) && message.rawAddress.isNotBlank()) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.READ, 0)
                    put(Telephony.Sms.SEEN, 0)
                }
                appContext.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    values,
                    "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.DATE} = ?",
                    arrayOf(message.rawAddress, message.timestampMillis.toString())
                )
            }
        }
    }

    fun deleteFromSystemProvider(systemIds: List<Long>) {
        if (systemIds.isEmpty()) return
        if (!isDefaultSmsApp()) {
            // Only the default SMS app may delete provider rows. Remember the IDs so sync doesn't re-import the
            // messages the user just deleted (they used to come back as new, often unread, on the next resume).
            addDeletedWhileNotDefault(TOMBSTONE_KIND_SMS, systemIds)
            return
        }
        runCatching {
            for (chunk in systemIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                appContext.contentResolver.delete(
                    Telephony.Sms.CONTENT_URI,
                    "${Telephony.Sms._ID} IN ($placeholders)",
                    args
                )
            }
        }
    }

    fun deleteMmsFromSystemProvider(systemMmsIds: List<Long>) {
        if (systemMmsIds.isEmpty()) return
        if (!isDefaultSmsApp()) {
            addDeletedWhileNotDefault(TOMBSTONE_KIND_MMS, systemMmsIds)
            return
        }
        runCatching {
            for (chunk in systemMmsIds.chunked(200)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = chunk.map { it.toString() }.toTypedArray()
                appContext.contentResolver.delete(
                    Telephony.Mms.CONTENT_URI,
                    "${Telephony.Mms._ID} IN ($placeholders)",
                    args
                )
            }
        }
    }

    // Provider rows (id + date only, no message content) deleted while MySms was not the default SMS app. The date is
    // kept because provider ids can be reused once the highest row is deleted: a record only applies while the row
    // with that id still has the same date.
    private val deletedWhileNotDefaultLock = Any()

    private fun deletedWhileNotDefaultFile(kind: String): File =
        File(appContext.noBackupFilesDir, "deleted_while_not_default_${kind}_rows.txt")

    private fun providerUriFor(kind: String): Uri =
        if (kind == TOMBSTONE_KIND_SMS) Telephony.Sms.CONTENT_URI else Telephony.Mms.CONTENT_URI

    private fun queryProviderDates(kind: String, ids: Collection<Long>): Map<Long, Long> {
        val result = HashMap<Long, Long>()
        for (chunk in ids.distinct().chunked(200)) {
            runCatching {
                appContext.contentResolver.query(
                    providerUriFor(kind),
                    arrayOf("_id", "date"),
                    "_id IN (${chunk.joinToString(",") { "?" }})",
                    chunk.map { it.toString() }.toTypedArray(),
                    null
                )?.use { cursor ->
                    while (cursor.moveToNext()) result[cursor.getLong(0)] = cursor.getLong(1)
                }
            }
        }
        return result
    }

    private fun addDeletedWhileNotDefault(kind: String, ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val dates = queryProviderDates(kind, ids)
        val lines = ids.distinct().mapNotNull { id -> dates[id]?.let { date -> "$id:$date" } }
        if (lines.isEmpty()) return
        synchronized(deletedWhileNotDefaultLock) {
            runCatching {
                deletedWhileNotDefaultFile(kind).appendText(lines.joinToString(separator = "\n", postfix = "\n"))
            }
        }
    }

    private fun readDeletedWhileNotDefault(kind: String): Map<Long, Long> = synchronized(deletedWhileNotDefaultLock) {
        runCatching {
            val file = deletedWhileNotDefaultFile(kind)
            if (!file.exists()) {
                emptyMap()
            } else {
                file.readLines().mapNotNull { line ->
                    val id = line.substringBefore(':').trim().toLongOrNull()
                    val date = line.substringAfter(':', "").trim().toLongOrNull()
                    if (id != null && date != null) id to date else null
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    /** Recorded rows that still exist with the same date; stale records (row gone or id reused) are pruned. */
    private fun liveDeletedWhileNotDefault(kind: String): Set<Long> {
        val recorded = readDeletedWhileNotDefault(kind)
        if (recorded.isEmpty()) return emptySet()
        val current = queryProviderDates(kind, recorded.keys)
        val live = recorded.filter { (id, date) -> current[id] == date }
        if (live.size != recorded.size) {
            synchronized(deletedWhileNotDefaultLock) {
                runCatching {
                    val file = deletedWhileNotDefaultFile(kind)
                    if (live.isEmpty()) {
                        file.delete()
                    } else {
                        file.writeText(live.entries.joinToString(separator = "\n", postfix = "\n") { "${it.key}:${it.value}" })
                    }
                }
            }
        }
        return live.keys
    }

    /** System SMS rows the user deleted while MySms was not the default app; sync must not re-import them. */
    fun getSmsIdsDeletedWhileNotDefault(): Set<Long> = liveDeletedWhileNotDefault(TOMBSTONE_KIND_SMS)

    /** System MMS rows the user deleted while MySms was not the default app; sync must not re-import them. */
    fun getMmsIdsDeletedWhileNotDefault(): Set<Long> = liveDeletedWhileNotDefault(TOMBSTONE_KIND_MMS)

    /**
     * Once MySms holds the default SMS role, completes deletions the user made earlier while it could not delete
     * provider rows (only rows whose id and date still match), then forgets them.
     */
    fun flushDeletionsMadeWhileNotDefault() {
        if (!isDefaultSmsApp()) return
        val smsIds = getSmsIdsDeletedWhileNotDefault()
        val mmsIds = getMmsIdsDeletedWhileNotDefault()
        if (smsIds.isNotEmpty()) deleteFromSystemProvider(smsIds.toList())
        if (mmsIds.isNotEmpty()) deleteMmsFromSystemProvider(mmsIds.toList())
        synchronized(deletedWhileNotDefaultLock) {
            runCatching { deletedWhileNotDefaultFile(TOMBSTONE_KIND_SMS).delete() }
            runCatching { deletedWhileNotDefaultFile(TOMBSTONE_KIND_MMS).delete() }
        }
    }

    fun wipeAllFromSystemProvider() {
        if (!isDefaultSmsApp()) return
        runCatching {
            appContext.contentResolver.delete(Telephony.Sms.CONTENT_URI, null, null)
            appContext.contentResolver.delete(Telephony.Mms.CONTENT_URI, null, null)
        }
    }

    fun sendMultipartSms(
        destinationAddress: String,
        messageText: String,
        messageId: Long = -1L,
        requestDeliveryReport: Boolean = true,
        subscriptionId: Int = -1
    ): Result<Unit> {
        if (!hasSendSmsPermission()) {
            return Result.failure(SecurityException("SEND_SMS permission or Default SMS role is required to transmit carrier SMS."))
        }
        return runCatching {
            val smsManager = resolveSmsManager(subscriptionId)
                ?: throw IllegalStateException("Device SmsManager unavailable.")
            val divided = runCatching { smsManager.divideMessage(messageText) }.getOrNull()
            val parts: ArrayList<String> = if (divided.isNullOrEmpty()) {
                splitSmsFallback(messageText)
            } else {
                ArrayList(divided)
            }

            val immutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val sentIntents = if (messageId > 0L) {
                ArrayList<PendingIntent>(parts.size).apply {
                    parts.indices.forEach { idx ->
                        val intent = Intent(appContext, SmsMmsStatusReceiver::class.java).apply {
                            action = SmsMmsStatusReceiver.ACTION_SMS_SENT
                            putExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
                            putExtra(SmsMmsStatusReceiver.EXTRA_SUBSCRIPTION_ID, subscriptionId)
                            putExtra(SmsMmsStatusReceiver.EXTRA_PART_INDEX, idx)
                            putExtra(SmsMmsStatusReceiver.EXTRA_PART_COUNT, parts.size)
                        }
                        add(
                            PendingIntent.getBroadcast(
                                appContext,
                                buildPendingIntentRequestCode(REQ_SMS_SENT, messageId, idx),
                                intent,
                                immutableFlags
                            )
                        )
                    }
                }
            } else null

            val deliveryIntents = if (messageId > 0L && requestDeliveryReport) {
                ArrayList<PendingIntent>(parts.size).apply {
                    parts.indices.forEach { idx ->
                        val intent = Intent(appContext, SmsMmsStatusReceiver::class.java).apply {
                            action = SmsMmsStatusReceiver.ACTION_SMS_DELIVERED
                            putExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
                            putExtra(SmsMmsStatusReceiver.EXTRA_SUBSCRIPTION_ID, subscriptionId)
                            putExtra(SmsMmsStatusReceiver.EXTRA_PART_INDEX, idx)
                            putExtra(SmsMmsStatusReceiver.EXTRA_PART_COUNT, parts.size)
                        }
                        add(
                            PendingIntent.getBroadcast(
                                appContext,
                                buildPendingIntentRequestCode(REQ_SMS_DELIVERED, messageId, idx),
                                intent,
                                immutableFlags
                            )
                        )
                    }
                }
            } else null

            smsManager.sendMultipartTextMessage(
                destinationAddress,
                null,
                parts,
                sentIntents,
                deliveryIntents
            )
        }
    }

    private fun splitSmsFallback(text: String): ArrayList<String> {
        if (text.isEmpty()) return arrayListOf("")
        val isGsm7 = text.all { it.code < 128 }
        val singleSegmentMax = if (isGsm7) 160 else 70
        if (text.length <= singleSegmentMax) return arrayListOf(text)
        val concatSegmentMax = if (isGsm7) 153 else 67
        val chunks = ArrayList<String>((text.length / concatSegmentMax) + 1)
        var start = 0
        while (start < text.length) {
            var end = (start + concatSegmentMax).coerceAtMost(text.length)
            if (end < text.length && end > start && text[end - 1].isHighSurrogate()) {
                end--
            }
            chunks.add(text.substring(start, end))
            start = end
        }
        return chunks
    }

    fun sendMultimediaMessage(
        pduBytes: ByteArray,
        messageId: Long,
        subscriptionId: Int = -1
    ): Result<File> {
        if (!hasSendSmsPermission()) {
            return Result.failure(SecurityException("SEND_SMS / Default SMS role is required to send carrier MMS."))
        }
        return runCatching {
            val smsManager = resolveSmsManager(subscriptionId)
                ?: throw IllegalStateException("Device SmsManager unavailable.")
            val now = System.currentTimeMillis()
            val pduDir = getMmsPduCacheDir()
            pruneStalePduCacheFiles(pduDir, now)

            val suffix = transientRequestCodeSeq.incrementAndGet()
            val pduFile = File(pduDir, "send_req_${messageId}_${now}_$suffix.pdu")
            pduFile.writeBytes(pduBytes)
            val contentUri = buildFileProviderUri(pduFile)

            grantCarrierUriPermissions(
                uri = contentUri,
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            )

            val sentIntent = Intent(appContext, SmsMmsStatusReceiver::class.java).apply {
                setPackage(appContext.packageName)
                action = SmsMmsStatusReceiver.ACTION_MMS_SENT
                putExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
                putExtra(SmsMmsStatusReceiver.EXTRA_PDU_FILE_PATH, pduFile.absolutePath)
                putExtra(SmsMmsStatusReceiver.EXTRA_SUBSCRIPTION_ID, subscriptionId)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                buildPendingIntentRequestCode(REQ_MMS_SENT, messageId),
                sentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            try {
                smsManager.sendMultimediaMessage(
                    appContext,
                    contentUri,
                    null,
                    null,
                    pendingIntent
                )
            } catch (t: Throwable) {
                runCatching { pduFile.delete() }
                throw t
            }
            pduFile
        }
    }

    private fun pruneStalePduCacheFiles(pduDir: File, nowMillis: Long) {
        val cutoff = nowMillis - STALE_PDU_TTL_MILLIS
        runCatching {
            pduDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".pdu") && file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun downloadMultimediaMessage(
        contentLocation: String,
        messageId: Long,
        transactionId: String,
        subscriptionId: Int = -1
    ): Result<File> {
        if (contentLocation.isBlank()) {
            return Result.failure(IllegalArgumentException("Missing MMS Content-Location URL."))
        }
        return runCatching {
            val smsManager = resolveSmsManager(subscriptionId)
                ?: throw IllegalStateException("Device SmsManager unavailable.")
            val pduFile = File(getMmsPduCacheDir(), "dl_conf_${messageId}_${System.currentTimeMillis()}.pdu")
            if (!pduFile.exists()) {
                pduFile.createNewFile()
            }
            val contentUri = buildFileProviderUri(pduFile)

            grantCarrierUriPermissions(
                uri = contentUri,
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )

            val dlIntent = Intent(appContext, SmsMmsStatusReceiver::class.java).apply {
                setPackage(appContext.packageName)
                action = SmsMmsStatusReceiver.ACTION_MMS_DOWNLOADED
                putExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
                putExtra(SmsMmsStatusReceiver.EXTRA_PDU_FILE_PATH, pduFile.absolutePath)
                putExtra(SmsMmsStatusReceiver.EXTRA_SUBSCRIPTION_ID, subscriptionId)
                putExtra("transaction_id", transactionId)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                buildPendingIntentRequestCode(REQ_MMS_DOWNLOADED, messageId),
                dlIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            smsManager.downloadMultimediaMessage(
                appContext,
                contentLocation,
                contentUri,
                null,
                pendingIntent
            )
            pduFile
        }
    }

    private fun grantCarrierUriPermissions(uri: Uri, flags: Int) {
        val carrierPackages = linkedSetOf(
            "com.android.mms.service",
            "com.android.phone",
            "com.android.providers.telephony"
        )
        runCatching {
            val resolveIntent = Intent("android.service.carrier.CarrierMessagingService")
            appContext.packageManager.queryIntentServices(resolveIntent, 0).forEach { info ->
                info.serviceInfo?.packageName?.takeIf { it.isNotBlank() }?.let(carrierPackages::add)
            }
        }
        carrierPackages.forEach { pkg ->
            runCatching { appContext.grantUriPermission(pkg, uri, flags) }
        }
    }

    private fun resolveEffectiveSubscriptionId(subscriptionId: Int): Int {
        if (subscriptionId > 0) return subscriptionId
        val defaultSmsSubId = runCatching { SubscriptionManager.getDefaultSmsSubscriptionId() }
            .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        return if (defaultSmsSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && defaultSmsSubId > 0) {
            defaultSmsSubId
        } else {
            -1
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveSmsManager(subscriptionId: Int): SmsManager? {
        val effectiveSubId = resolveEffectiveSubscriptionId(subscriptionId)
        return if (effectiveSubId > 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(SmsManager::class.java)
                    ?.createForSubscriptionId(effectiveSubId)
                    ?: runCatching { SmsManager.getDefault() }.getOrNull()
            } else {
                runCatching { SmsManager.getSmsManagerForSubscriptionId(effectiveSubId) }.getOrNull()
                    ?: runCatching { SmsManager.getDefault() }.getOrNull()
            }
        } else {
            runCatching { SmsManager.getDefault() }.getOrNull()
                ?: appContext.getSystemService(SmsManager::class.java)
        }
    }

    private fun buildPendingIntentRequestCode(actionTag: Int, messageId: Long, partIndex: Int = 0): Int {
        if (messageId <= 0L) {
            val seq = transientRequestCodeSeq.incrementAndGet() and 0x00FF_FFFF
            return -(((actionTag and 0xF) shl 24) or seq).coerceAtLeast(1)
        }
        var h = (messageId xor (messageId ushr 32)).toInt()
        h = h * 31 + partIndex
        h = h * 31 + actionTag
        return (h and 0x7FFF_FFFF).let { if (it == 0) actionTag else it }
    }

    companion object {
        // Above this many new messages (a first import) one full scan is cheaper than an id list.
        private const val TARGETED_SCAN_MAX_IDS = 900
        private const val TOMBSTONE_KIND_SMS = "sms"
        private const val TOMBSTONE_KIND_MMS = "mms"
        private const val REQ_SMS_SENT = 1
        private const val REQ_SMS_DELIVERED = 2
        private const val REQ_MMS_SENT = 3
        private const val REQ_MMS_DOWNLOADED = 4

        private const val DEFAULT_MMS_MAX_MESSAGE_SIZE_BYTES = 307_200
        private const val MMS_PDU_OVERHEAD_RESERVE_BYTES = 24_576
        private const val MIN_PER_IMAGE_BUDGET_BYTES = 24_576
        private const val STALE_PDU_TTL_MILLIS = 900_000L

        private val SAFE_EXT_REGEX = Regex("^[a-z0-9]{1,6}$")

        private val FALLBACK_EXT_TO_MIME = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "heic" to "image/heic",
            "heif" to "image/heif",
            "bmp" to "image/bmp",
            "mp4" to "video/mp4",
            "3gp" to "video/3gpp",
            "mp3" to "audio/mpeg",
            "aac" to "audio/aac",
            "amr" to "audio/amr",
            "ogg" to "audio/ogg",
            "vcf" to "text/x-vcard",
            "txt" to "text/plain",
            "pdf" to "application/pdf"
        )

        private val TRUSTED_STORE_INSTALLERS = setOf(
            "com.android.vending",
            "com.amazon.venezia",
            "com.sec.android.app.samsungapps"
        )

        private val JIO_OPERATOR_REGEX = Regex("""(?:^|[^A-Za-z])jio(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE)

        private fun isJioMccMnc(mccMnc: String?): Boolean {
            val clean = mccMnc?.trim()?.filter { it in '0'..'9' } ?: return false
            if (clean.length < 5) return false
            val mcc = clean.substring(0, 3)
            val mnc = clean.substring(3).toIntOrNull() ?: return false
            return mcc == "405" && mnc in 840..874
        }

        fun evaluateCarrierMmsSupport(
            mmsEnabledConfig: Boolean?,
            simOperatorMccMnc: String?,
            networkOperatorMccMnc: String?,
            simOperatorName: String?,
            networkOperatorName: String?
        ): CarrierMmsSupportStatus {
            val isJioPlmn = isJioMccMnc(simOperatorMccMnc) || isJioMccMnc(networkOperatorMccMnc)
            val isJioName = (simOperatorName != null && JIO_OPERATOR_REGEX.containsMatchIn(simOperatorName)) ||
                (networkOperatorName != null && JIO_OPERATOR_REGEX.containsMatchIn(networkOperatorName))
            val isJio = isJioPlmn || isJioName
            val rawLabel = simOperatorName?.trim()?.takeIf { it.isNotEmpty() }
                ?: networkOperatorName?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedLabel = rawLabel ?: if (isJioPlmn) "Jio" else null
            if (mmsEnabledConfig == false || isJio) {
                val reason = if (resolvedLabel != null) {
                    "Your carrier ($resolvedLabel) does not support carrier MMS"
                } else {
                    "Your carrier does not support carrier MMS"
                }
                return CarrierMmsSupportStatus(
                    isSupported = false,
                    carrierLabel = resolvedLabel,
                    userReason = reason
                )
            }
            return CarrierMmsSupportStatus(
                isSupported = true,
                carrierLabel = resolvedLabel,
                userReason = null
            )
        }
    }
}

fun MmsAttachmentEntity.suggestedSaveFileName(): String {
    val ext = when (contentType.substringBefore(';').trim().lowercase(Locale.ROOT)) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "video/mp4" -> "mp4"
        "video/3gpp" -> "3gp"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/aac" -> "aac"
        "audio/amr" -> "amr"
        "audio/ogg" -> "ogg"
        "text/x-vcard", "text/vcard" -> "vcf"
        "text/plain" -> "txt"
        "application/pdf" -> "pdf"
        else -> "bin"
    }
    val raw = fileName?.trim()?.takeIf { it.isNotEmpty() }
        ?: localFilePath?.let { File(it).name }?.takeIf { it.isNotEmpty() }
        ?: "mms_attachment_${id.coerceAtLeast(1L)}.$ext"
    val safe = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').ifEmpty { "mms_attachment.$ext" }
    return if (safe.contains('.')) safe else "$safe.$ext"
}
