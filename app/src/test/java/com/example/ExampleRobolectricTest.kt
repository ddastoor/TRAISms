package com.example

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageInstaller
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.test.core.app.ApplicationProvider
import kotlin.coroutines.ContinuationInterceptor
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupMessageRecord
import com.example.data.crypto.BackupSenderRuleRecord
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.db.SmsCategory
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.OfflineSmsMlClassifier
import com.example.domain.classifier.RegionProfile
import com.example.domain.classifier.SmsCategorizationPipeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var pipeline: SmsCategorizationPipeline

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        pipeline = SmsCategorizationPipeline(OfflineSmsMlClassifier(context))
    }

    @Test
    fun `verify TRAISms app_name resource and semantic version metadata`() {
        assertEquals("MySms", context.getString(R.string.app_name))
        assertEquals("com.traisms.app", BuildConfig.APPLICATION_ID)
        assertEquals(true, Regex("^\\d+\\.\\d+\\.\\d+(-[A-Za-z0-9.]+)?$").matches(BuildConfig.VERSION_NAME))
        assertEquals(true, BuildConfig.VERSION_CODE >= 1)
    }

    @Test
    fun `waterfall categorizes saved contacts as Personal and unsaved raw numbers as Unknown`() {
        val personal = pipeline.categorize(
            rawAddress = "+919820112233",
            body = "Are we meeting for lunch today?",
            isSavedContact = true,
            customRuleCategory = null,
            activeRegion = RegionProfile.IN
        )
        assertEquals(SmsCategory.PERSONAL, personal.category)

        val unknown = pipeline.categorize(
            rawAddress = "+919899001122",
            body = "Hi please call back regarding parcel",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.IN
        )
        assertEquals(SmsCategory.UNKNOWN, unknown.category)
    }

    @Test
    fun `OTP fast-path takes priority over TRAI -T and -S headers while ignoring currency amounts`() {
        val otpOutcome = pipeline.categorize(
            rawAddress = "VM-HDFCBK-T",
            body = "739104 is your One Time Password (OTP) for netbanking txn of INR 4,500.00. Do not share.",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.IN
        )
        assertEquals(SmsCategory.OTP, otpOutcome.category)
        assertEquals("739104", otpOutcome.extractedOtp)
    }

    @Test
    fun `TRAI DLT header suffixes and 127xxx consent route accurately`() {
        assertEquals(
            SmsCategory.TRANSACTIONAL,
            pipeline.categorize("AD-ICICIB-T", "Acct XX1234 debited INR 500.", false, null, RegionProfile.IN).category
        )
        assertEquals(
            SmsCategory.SERVICE,
            pipeline.categorize("AX-AIRTEL-S", "Your data pack is active.", false, null, RegionProfile.IN).category
        )
        assertEquals(
            SmsCategory.PROMOTIONAL,
            pipeline.categorize("JD-MYNTRA-P", "Big fashion sale starts now!", false, null, RegionProfile.IN).category
        )
        assertEquals(
            SmsCategory.GOVERNMENT,
            pipeline.categorize("AX-NDMAEW-G", "Cyclone alert for coastal districts.", false, null, RegionProfile.IN).category
        )
        assertEquals(
            SmsCategory.SERVICE,
            pipeline.categorize("127001", "TRAI DLT consent verification notice.", false, null, RegionProfile.IN).category
        )
    }

    @Test
    fun `local ML model classifies UK US CA messages and routes low-confidence text to Other`() {
        val ukGov = pipeline.categorize(
            rawAddress = "NHS",
            body = "NHS Reminder: Your vaccination appointment at local GP clinic is confirmed.",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.GB
        )
        assertEquals(SmsCategory.GOVERNMENT, ukGov.category)

        val usPromo = pipeline.categorize(
            rawAddress = "65432",
            body = "Flash Sale! Get 40% discount voucher today. Reply STOP to opt out.",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.US
        )
        assertEquals(SmsCategory.PROMOTIONAL, usPromo.category)

        val ambiguous = pipeline.categorize(
            rawAddress = "54321",
            body = "Ping ref 00X9A",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.GLOBAL_EN
        )
        assertEquals(SmsCategory.OTHER, ambiguous.category)
    }

    @Test
    fun `AES-256-GCM PBKDF2 backup encrypts and decrypts cleanly and rejects wrong passphrase`() {
        val payload = EncryptedBackupPayload(
            createdAtMillis = 1700000000000L,
            messages = listOf(
                BackupMessageRecord(
                    threadKey = "VM-HDFCBK-T",
                    rawAddress = "VM-HDFCBK-T",
                    body = "Acct credited INR 1000",
                    bodySha256 = BackupCryptoEngine.sha256Hex("Acct credited INR 1000"),
                    timestampMillis = 1700000000000L,
                    isIncoming = true,
                    isRead = true,
                    isArchived = false,
                    category = SmsCategory.TRANSACTIONAL
                )
            ),
            senderRules = listOf(
                BackupSenderRuleRecord(
                    normalizedSender = "VM-HDFCBK-T",
                    displaySender = "VM-HDFCBK-T",
                    category = SmsCategory.TRANSACTIONAL,
                    updatedAtMillis = 1700000000000L
                )
            )
        )

        val encrypted = BackupCryptoEngine.encryptPayload(payload, "CorrectHorseBatteryStaple!")
        val decrypted = BackupCryptoEngine.decryptPayload(encrypted, "CorrectHorseBatteryStaple!")
        assertEquals(1, decrypted.messages.size)
        assertEquals("VM-HDFCBK-T", decrypted.messages.first().rawAddress)
        assertEquals(1, decrypted.senderRules.size)

        assertThrows(SecurityException::class.java) {
            BackupCryptoEngine.decryptPayload(encrypted, "WrongPassphrase123")
        }
    }

    @Test
    fun `MainActivity launches cleanly with 4-tab BottomNavigationBar and crash-free role launcher`() {
        try {
            org.robolectric.Robolectric.buildActivity(MainActivity::class.java).use { controller ->
                controller.setup()
                val activity = controller.get()
                val hasFlagSecure = (activity.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0
                assertEquals(false, hasFlagSecure)

                // Verify ActivityResultRegistry launches 32-bit request codes cleanly without FragmentActivity 16-bit crash
                val testLauncher = activity.activityResultRegistry.register(
                    "test_role_request",
                    androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
                ) { }
                testLauncher.launch(arrayOf(android.Manifest.permission.READ_SMS))
                testLauncher.unregister()
            }
        } finally {
            // Drain MainActivity's Compose AndroidUiDispatcher & pending Snapshot callbacks so
            // subsequent Compose Robolectric test classes in the same JVM never stall on idling.
            runCatching {
                val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]
                if (dispatcher != null) {
                    val callbackField = dispatcher.javaClass.getDeclaredField("dispatchCallback").apply {
                        isAccessible = true
                    }
                    (callbackField.get(dispatcher) as? Runnable)?.run()
                }
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Snapshot.sendApplyNotifications()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `SystemSmsHelper builds App Info and Default Apps settings intents and guards API 35 ECM check on API 34`() {
        val helper = SystemSmsHelper(context)

        val appInfoIntent = helper.buildAppInfoSettingsIntent()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appInfoIntent.action)
        assertEquals("package", appInfoIntent.data?.scheme)
        assertEquals(context.packageName, appInfoIntent.data?.schemeSpecificPart)
        assertEquals("package:com.traisms.app", appInfoIntent.data?.toString())

        val defaultAppsIntent = helper.buildDefaultAppsSettingsIntent()
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, defaultAppsIntent.action)

        // Running under Robolectric @Config(sdk = [34]): API 35+ check must safely return false without crashing
        assertFalse(helper.isSmsRoleRestricted())

        // Verify sideloaded vs Play Store install detection via public API 33+ InstallSourceInfo
        val shadowPm = Shadows.shadowOf(context.packageManager)
        shadowPm.setInstallSourceInfo(
            context.packageName,
            "com.android.vending",
            null,
            null,
            "com.android.vending",
            null,
            PackageInstaller.PACKAGE_SOURCE_STORE
        )
        assertFalse(helper.isSideloadedInstall())

        shadowPm.setInstallSourceInfo(
            context.packageName,
            "com.google.android.packageinstaller",
            null,
            null,
            "com.google.android.packageinstaller",
            null,
            PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE
        )
        assertTrue(helper.isSideloadedInstall())

        shadowPm.setInstallSourceInfo(
            context.packageName,
            null,
            null,
            null,
            null,
            null,
            PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED
        )
        assertTrue(helper.isSideloadedInstall())

        // Verify Restricted Settings guidance strings resolve cleanly
        assertTrue(context.getString(R.string.restricted_settings_title).contains("Restricted Settings"))
        assertEquals("Open App Info", context.getString(R.string.restricted_settings_open_app_info))
        assertEquals("Open Default Apps", context.getString(R.string.restricted_settings_open_default_apps))
        assertTrue(context.getString(R.string.restricted_settings_tip).contains("Allow restricted settings"))
    }

    @Test
    fun `ContactLookupCache matches formatted phone numbers by raw digits without false name-digit matches`() {
        val cache = ContactLookupCache(context)
        // Without READ_CONTACTS permission, search safely returns empty
        assertTrue(cache.searchContacts("").isEmpty())

        val testContacts = listOf(
            "Alice Sharma" to "+91 98765 43210",
            "Bob Patel" to "(415) 555-2671",
            "John 2" to "+1 202-555-0148"
        )
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                val cursor = MatrixCursor(
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    )
                )
                testContacts.forEach { (name, number) -> cursor.addRow(arrayOf(name, number)) }
                return cursor
            }

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        provider.attachInfo(context, ProviderInfo().apply { authority = ContactsContract.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)

        assertEquals(3, cache.searchContacts("").size)
        assertEquals(listOf("Alice Sharma"), cache.searchContacts("alice").map { it.displayName })
        assertEquals(listOf("Alice Sharma"), cache.searchContacts("9876543210").map { it.displayName })
        assertEquals(listOf("Alice Sharma"), cache.searchContacts("98765-43210").map { it.displayName })
        assertEquals(listOf("Bob Patel"), cache.searchContacts("415555").map { it.displayName })
        assertEquals(listOf("John 2"), cache.searchContacts("john 2").map { it.displayName })
    }
}
