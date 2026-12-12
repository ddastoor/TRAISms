package com.example

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.ContentObserver
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Telephony
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.DatabaseKeyFailure
import com.example.data.crypto.DatabaseKeyState
import com.example.data.crypto.VaultRecovery
import com.example.data.db.SmsCategory
import com.example.data.sms.CarrierMmsUnsupportedException
import com.example.data.sms.DueSmsReminderEvent
import com.example.data.sms.IncomingShareHandler
import com.example.data.sms.SharedAttachmentDraft
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SmsReminderScheduler
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.BrandThreadMerger
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.TraiDndReporter
import com.example.ui.AssignCategoryRequest
import com.example.ui.MainViewModel
import com.example.ui.archive.ArchiveScreen
import com.example.ui.automation.AutomationAndDigestScreen
import com.example.ui.backup.BackupScreen
import com.example.ui.common.AutoShrinkText
import com.example.ui.common.InAppDueReminderBanner
import com.example.ui.common.MoveSenderCategoryBottomSheet
import com.example.ui.common.twoLineTopAppBarHeight
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.privacy.BlockedAndSpamScreen
import com.example.ui.privacy.ChatLockPinVerifyDialog
import com.example.ui.privacy.LockedVaultScreen
import com.example.ui.recovery.VaultRecoveryScreen
import com.example.ui.reminders.RemindersScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.starred.StarredVaultScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.ui.thread.ThreadDetailScreen
import com.example.ui.trash.TrashScreen
import com.example.ui.travel.TripsAndParcelsScreen
import com.example.widget.TraiSmsHomeWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// Type-Safe Navigation Routes
@Serializable
object MessagesRoute

@Serializable
object ArchiveRoute

@Serializable
object TrashRoute

@Serializable
object BackupRoute

@Serializable
object SettingsRoute

@Serializable
object OnboardingRoute

@Serializable
object StarredVaultRoute

@Serializable
object RemindersRoute

@Serializable
object MoneyAndBillsRoute

@Serializable
object TripsAndParcelsRoute

@Serializable
object AutomationAndDigestRoute

@Serializable
object LockedVaultRoute

@Serializable
object BlockedAndSpamRoute

@Serializable
data class ThreadDetailRoute(val threadKey: String)

@Serializable
data class ComposeSmsRoute(
    val initialRecipient: String = "",
    val initialBody: String = "",
    val isFromShareTarget: Boolean = false,
    val sharedAttachmentsJson: String = ""
)

object TraiSmsLauncherShortcuts {
    const val ACTION_SHORTCUT_COMPOSE = "com.traisms.app.action.SHORTCUT_COMPOSE"
    const val ACTION_SHORTCUT_MONEY_BILLS = "com.traisms.app.action.SHORTCUT_MONEY_BILLS"
    const val ACTION_SHORTCUT_REMINDERS = "com.traisms.app.action.SHORTCUT_REMINDERS"
    const val ACTION_SHORTCUT_LOCKED_VAULT = "com.traisms.app.action.SHORTCUT_LOCKED_VAULT"
}

data class PendingExternalAction(
    val openThreadKey: String? = null,
    val focusMessageId: Long? = null,
    val openLockedVault: Boolean = false,
    val composeRecipient: String? = null,
    val composeBody: String? = null,
    val isShareTarget: Boolean = false,
    val sharedAttachments: List<SharedAttachmentDraft> = emptyList(),
    val assignCategoryRequest: AssignCategoryRequest? = null,
    val widgetDestination: String? = null,
    val shortcutDestination: String? = null
)

/**
 * Single-Activity entry point extending `ComponentActivity` directly so Jetpack Compose
 * `rememberLauncherForActivityResult` uses 32-bit `ActivityResultRegistry` request codes cleanly
 * without legacy FragmentActivity 16-bit requestCode restrictions.
 */
/**
 * Holds a deep link / share / notification action that is waiting for App Lock unlock. A ViewModel survives
 * configuration changes, so rotating the phone at the lock prompt no longer drops the action (the intent extras
 * were already consumed, so it could not be parsed again).
 */
class PendingExternalActionHolder : ViewModel() {
    val actionState = mutableStateOf<PendingExternalAction?>(null)

    /** Bumped for every new intent, so a share still copying files can't replace a newer action (e.g. a tapped notification). */
    var intentGeneration: Int = 0

    /** The share-staging copy in flight, cancelled when a newer intent arrives. */
    var stagingJob: Job? = null
}

class MainActivity : ComponentActivity() {

    private val pendingActionHolder: PendingExternalActionHolder by viewModels()
    private var pendingExternalAction: PendingExternalAction?
        get() = pendingActionHolder.actionState.value
        set(value) {
            pendingActionHolder.actionState.value = value
        }
    private var isRequestingDefaultSmsRole = false
    private var isRequestingCompanionPermissions = false
    private var isRequestingDeviceCredential = false
    private var hasEnteredStopped = false
    private var promptedDefaultSmsThisForeground by mutableStateOf(false)
    private var promptedCompanionPermsThisSession by mutableStateOf(false)
    private var foregroundEpoch by mutableIntStateOf(0)
    private var onDefaultSmsRoleReturned: (() -> Unit)? = null
    private var onCompanionPermissionsReturned: (() -> Unit)? = null
    private var onEnsureObserverRegistered: (() -> Unit)? = null
    private var pendingDeviceCredentialCallback: ((Boolean) -> Unit)? = null

    private val defaultSmsRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isRequestingDefaultSmsRole = false
        onDefaultSmsRoleReturned?.invoke()
    }

    private val companionPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        isRequestingCompanionPermissions = false
        onCompanionPermissionsReturned?.invoke()
    }

    private val deviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isRequestingDeviceCredential = false
        val callback = pendingDeviceCredentialCallback
        pendingDeviceCredentialCallback = null
        callback?.invoke(result.resultCode == RESULT_OK)
    }

    internal fun launchLegacyDeviceCredentialConfirm(
        title: String,
        subtitle: String,
        onResult: (Boolean) -> Unit
    ) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        @Suppress("DEPRECATION")
        val confirmIntent = runCatching {
            keyguard?.createConfirmDeviceCredentialIntent(title, subtitle)
        }.getOrNull()
        if (confirmIntent == null) {
            onResult(false)
            return
        }
        isRequestingDeviceCredential = true
        pendingDeviceCredentialCallback = onResult
        try {
            deviceCredentialLauncher.launch(confirmIntent)
        } catch (_: Throwable) {
            isRequestingDeviceCredential = false
            pendingDeviceCredentialCallback = null
            onResult(false)
        }
    }

    internal var isRequestingBiometricPrompt: Boolean = false

    // The default-SMS role and runtime-permission dialogs are translucent, so MainActivity only stops behind
    // them when the user leaves the task (Home/Recents). That must still re-lock App Lock on return.
    private var stoppedWhileSystemDialogUp = false
    private var stoppedAtElapsedMillis = 0L

    // How long the app was last in the background, for the App Lock grace period (MAX = unknown, always re-lock).
    private var lastBackgroundDurationMillis by mutableLongStateOf(Long.MAX_VALUE)

    override fun onStart() {
        super.onStart()
        lastBackgroundDurationMillis = if (stoppedAtElapsedMillis > 0L) {
            SystemClock.elapsedRealtime() - stoppedAtElapsedMillis
        } else {
            Long.MAX_VALUE
        }
        if (stoppedWhileSystemDialogUp && !hasEnteredStopped) {
            stoppedWhileSystemDialogUp = false
            // Re-lock only; keep promptedDefaultSmsThisForeground so the role prompt isn't re-shown in a loop.
            foregroundEpoch += 1
        }
        stoppedWhileSystemDialogUp = false
        if (hasEnteredStopped) {
            hasEnteredStopped = false
            promptedDefaultSmsThisForeground = false
            foregroundEpoch += 1
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) stoppedAtElapsedMillis = SystemClock.elapsedRealtime()
        if (!isRequestingCompanionPermissions && !isRequestingDeviceCredential && !isRequestingBiometricPrompt) {
            if (!isChangingConfigurations && !isRequestingDefaultSmsRole) {
                hasEnteredStopped = true
            }
        }
        if (!isChangingConfigurations && (isRequestingDefaultSmsRole || isRequestingCompanionPermissions)) {
            stoppedWhileSystemDialogUp = true
        }
    }

    fun maybePromptCompanionPermissions(systemSmsHelper: SystemSmsHelper) {
        if (promptedCompanionPermsThisSession ||
            isRequestingCompanionPermissions ||
            isRequestingDefaultSmsRole
        ) {
            return
        }
        val missing = systemSmsHelper.getMissingCompanionPermissions()
        if (missing.isEmpty()) return
        promptedCompanionPermsThisSession = true
        isRequestingCompanionPermissions = true
        try {
            companionPermissionsLauncher.launch(missing.toTypedArray())
        } catch (_: Exception) {
            isRequestingCompanionPermissions = false
        }
    }

    fun maybePromptDefaultSmsRoleOnLaunch(systemSmsHelper: SystemSmsHelper) {
        if (systemSmsHelper.isDefaultSmsApp() ||
            promptedDefaultSmsThisForeground ||
            isRequestingDefaultSmsRole
        ) {
            return
        }
        promptedDefaultSmsThisForeground = true
        isRequestingDefaultSmsRole = true

        val primaryIntent = systemSmsHelper.createDefaultSmsRequestIntent()
        if (primaryIntent == null) {
            isRequestingDefaultSmsRole = false
            return
        }

        try {
            defaultSmsRoleLauncher.launch(primaryIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                defaultSmsRoleLauncher.launch(systemSmsHelper.createFallbackDefaultSmsIntent())
            } catch (_: Exception) {
                isRequestingDefaultSmsRole = false
            }
        } catch (_: Exception) {
            isRequestingDefaultSmsRole = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.WHITE,
                android.graphics.Color.LTGRAY
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.WHITE,
                android.graphics.Color.LTGRAY
            )
        )
        val appContainer = (applicationContext as TraiSmsApp).container
        // Before anything opens the database: if its key can't be unlocked, explain and offer recovery instead of
        // crashing at every launch.
        val databaseKey = VaultRecovery.check(appContainer)
        if (databaseKey is DatabaseKeyState.Unavailable) {
            showVaultRecovery(appContainer, databaseKey.failure)
            return
        }
        if (savedInstanceState == null) {
            pendingExternalAction = parseExternalIntent(intent, appContainer.systemSmsHelper)
        }

        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)

        setContent {
            val mainViewModel: MainViewModel = viewModel(
                factory = MainViewModel.provideFactory(appContainer)
            )
            onDefaultSmsRoleReturned = {
                onEnsureObserverRegistered?.invoke()
                mainViewModel.refreshPermissionsAndSyncIfAuthorized(forceContactRefresh = true)
                maybePromptCompanionPermissions(mainViewModel.systemSmsHelper)
            }
            onCompanionPermissionsReturned = {
                onEnsureObserverRegistered?.invoke()
                mainViewModel.refreshPermissionsAndSyncIfAuthorized(forceContactRefresh = true)
            }
            val settings by mainViewModel.settings.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val effectiveDarkTheme = when (settings.themeMode) {
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK, AppThemeMode.AMOLED_BLACK -> true
                AppThemeMode.SYSTEM -> systemDark
            }
            DisposableEffect(effectiveDarkTheme, settings.themeMode) {
                val barColor = when {
                    settings.themeMode == AppThemeMode.AMOLED_BLACK -> android.graphics.Color.BLACK
                    effectiveDarkTheme -> android.graphics.Color.rgb(18, 24, 32)
                    else -> android.graphics.Color.WHITE
                }
                enableEdgeToEdge(
                    statusBarStyle = if (effectiveDarkTheme) {
                        SystemBarStyle.dark(barColor)
                    } else {
                        SystemBarStyle.light(barColor, android.graphics.Color.LTGRAY)
                    },
                    navigationBarStyle = if (effectiveDarkTheme) {
                        SystemBarStyle.dark(barColor)
                    } else {
                        SystemBarStyle.light(barColor, android.graphics.Color.LTGRAY)
                    }
                )
                onDispose {}
            }

            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                mainViewModel.refreshPermissionsAndSyncIfAuthorized()
                mainViewModel.syncPendingReminders()
            }

            DisposableEffect(this@MainActivity, mainViewModel) {
                val handler = Handler(Looper.getMainLooper())
                var pendingSyncRunnable: Runnable? = null
                var observerRegistered = false
                val observer = object : ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) {
                        if (!mainViewModel.systemSmsHelper.hasReadSmsPermission()) return
                        pendingSyncRunnable?.let { handler.removeCallbacks(it) }
                        val task = Runnable {
                            if (mainViewModel.systemSmsHelper.hasReadSmsPermission()) {
                                mainViewModel.refreshPermissionsAndSyncIfAuthorized()
                            }
                        }
                        pendingSyncRunnable = task
                        handler.postDelayed(task, 500L)
                    }
                }
                fun ensureObserverRegistered() {
                    if (observerRegistered || !mainViewModel.systemSmsHelper.hasReadSmsPermission()) return
                    val uris = listOf(
                        Telephony.MmsSms.CONTENT_URI,
                        Telephony.Sms.CONTENT_URI,
                        Telephony.Mms.CONTENT_URI
                    )
                    var anyRegistered = false
                    for (uri in uris) {
                        val ok = runCatching {
                            contentResolver.registerContentObserver(uri, true, observer)
                        }.isSuccess
                        if (ok) anyRegistered = true
                    }
                    if (anyRegistered) {
                        observerRegistered = true
                    }
                }
                onEnsureObserverRegistered = { ensureObserverRegistered() }
                val lifecycleOwner = this@MainActivity
                val lifecycleObserver = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START,
                        Lifecycle.Event.ON_RESUME -> {
                            ensureObserverRegistered()
                        }
                        Lifecycle.Event.ON_STOP -> {
                            pendingSyncRunnable?.let { handler.removeCallbacks(it) }
                            pendingSyncRunnable = null
                            if (observerRegistered) {
                                runCatching { contentResolver.unregisterContentObserver(observer) }
                                observerRegistered = false
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
                onDispose {
                    onEnsureObserverRegistered = null
                    pendingSyncRunnable?.let { handler.removeCallbacks(it) }
                    runCatching { contentResolver.unregisterContentObserver(observer) }
                    observerRegistered = false
                    lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                }
            }

            TraiSmsTheme(
                themeMode = settings.themeMode,
                smsFontSize = settings.smsFontSize,
                smsFontBold = settings.smsFontBold
            ) {
                TraiSmsPrimaryApp(
                    activity = this@MainActivity,
                    viewModel = mainViewModel,
                    pendingExternalAction = pendingExternalAction,
                    onConsumeExternalAction = { pendingExternalAction = null },
                    foregroundEpoch = foregroundEpoch,
                    lastBackgroundDurationMillis = lastBackgroundDurationMillis,
                    onRequestDefaultSmsPopup = { maybePromptDefaultSmsRoleOnLaunch(mainViewModel.systemSmsHelper) },
                    onRequestCompanionPermissionsIfNeeded = { maybePromptCompanionPermissions(mainViewModel.systemSmsHelper) }
                )
            }
        }
    }

    /** Restarts MySms after a fresh start (its keys and database are held open by this process); tests replace it. */
    @VisibleForTesting
    internal var restartAfterVaultReset: () -> Unit = {
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        Runtime.getRuntime().exit(0)
    }

    private fun showVaultRecovery(appContainer: AppContainer, failure: DatabaseKeyFailure) {
        val asksForScreenLock = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        setContent {
            TraiSmsTheme {
                var stillLocked by rememberSaveable { mutableStateOf(false) }
                VaultRecoveryScreen(
                    failure = failure,
                    stillLocked = stillLocked,
                    asksForScreenLock = asksForScreenLock,
                    onTryAgain = {
                        if (VaultRecovery.check(appContainer) is DatabaseKeyState.Ok) recreate() else stillLocked = true
                    },
                    onStartFresh = {
                        val startFresh = {
                            VaultRecovery.startFresh(this, failure)
                            restartAfterVaultReset()
                        }
                        // Deleting MySms' data needs the phone's owner: the screen lock, when the phone has one.
                        if (asksForScreenLock) {
                            launchLegacyDeviceCredentialConfirm(
                                title = "Start MySms fresh",
                                subtitle = "Confirm it's you to delete MySms' locked copy"
                            ) { confirmed -> if (confirmed) startFresh() }
                        } else {
                            startFresh()
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val systemSmsHelper = (applicationContext as TraiSmsApp).container.systemSmsHelper
        pendingExternalAction = parseExternalIntent(intent, systemSmsHelper)
    }

    private fun parseExternalIntent(
        intent: Intent?,
        systemSmsHelper: SystemSmsHelper
    ): PendingExternalAction? {
        // A newer intent wins over a share whose files are still being copied.
        pendingActionHolder.intentGeneration++
        pendingActionHolder.stagingJob?.cancel()
        pendingActionHolder.stagingJob = null
        if (intent == null) return null
        // Relaunched from Recents after the task's root was finished (Back on API <= 30): the task still carries
        // the original notification/share/deep-link intent, which was already handled. Don't replay it.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null

        val hadNotificationIdExtra = intent.hasExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID)
        if (hadNotificationIdExtra) {
            val notificationId = intent.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0)
            SmsNotificationHelper.cancelNotification(this, notificationId)
            intent.removeExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID)
        }

        if (intent.action == SmsNotificationHelper.ACTION_ASSIGN_CATEGORY) {
            val threadKey = intent.getStringExtra(SmsNotificationHelper.EXTRA_THREAD_KEY)?.trim().orEmpty()
            val rawAddress = intent.getStringExtra(SmsNotificationHelper.EXTRA_RAW_ADDRESS)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: threadKey
            val senderTitle = intent.getStringExtra(SmsNotificationHelper.EXTRA_SENDER_TITLE)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: rawAddress
            val currentCategory = intent.getStringExtra(SmsNotificationHelper.EXTRA_CURRENT_CATEGORY)
                ?.trim()
                ?.let { raw -> runCatching { SmsCategory.valueOf(raw) }.getOrNull() }
                ?: SmsCategory.OTHER

            if (!hadNotificationIdExtra && threadKey.isNotEmpty()) {
                SmsNotificationHelper.cancelNotification(
                    this,
                    SmsNotificationHelper.notificationIdForThread(threadKey)
                )
            }

            intent.action = null
            intent.removeExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID)
            intent.removeExtra(SmsNotificationHelper.EXTRA_THREAD_KEY)
            intent.removeExtra(SmsNotificationHelper.EXTRA_RAW_ADDRESS)
            intent.removeExtra(SmsNotificationHelper.EXTRA_SENDER_TITLE)
            intent.removeExtra(SmsNotificationHelper.EXTRA_CURRENT_CATEGORY)

            if (threadKey.isNotEmpty()) {
                return PendingExternalAction(
                    assignCategoryRequest = AssignCategoryRequest(
                        threadKey = threadKey,
                        rawAddress = rawAddress,
                        senderTitle = senderTitle,
                        currentCategory = currentCategory
                    )
                )
            }
            return null
        }

        if (intent.getBooleanExtra(SmsNotificationHelper.EXTRA_OPEN_LOCKED_VAULT, false)) {
            intent.removeExtra(SmsNotificationHelper.EXTRA_OPEN_LOCKED_VAULT)
            return PendingExternalAction(openLockedVault = true)
        }

        val threadKeyExtra = intent.getStringExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY)?.trim()
        if (!threadKeyExtra.isNullOrEmpty()) {
            val focusMsgId = intent.getLongExtra(SmsNotificationHelper.EXTRA_FOCUS_MESSAGE_ID, -1L)
                .takeIf { it > 0L }
            val reminderIdToCancel = intent.getLongExtra(SmsNotificationHelper.EXTRA_COMPLETE_REMINDER_ID, -1L)
                .takeIf { it > 0L }
            if (reminderIdToCancel != null) {
                SmsNotificationHelper.cancelSmsReminderNotification(this, reminderIdToCancel)
            } else if (!hadNotificationIdExtra) {
                SmsNotificationHelper.cancelNotification(
                    this,
                    SmsNotificationHelper.notificationIdForThread(threadKeyExtra)
                )
            }
            intent.removeExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY)
            intent.removeExtra(SmsNotificationHelper.EXTRA_FOCUS_MESSAGE_ID)
            intent.removeExtra(SmsNotificationHelper.EXTRA_COMPLETE_REMINDER_ID)
            return PendingExternalAction(
                openThreadKey = threadKeyExtra,
                focusMessageId = focusMsgId
            )
        }

        when (intent.action) {
            TraiSmsLauncherShortcuts.ACTION_SHORTCUT_COMPOSE,
            TraiSmsLauncherShortcuts.ACTION_SHORTCUT_MONEY_BILLS,
            TraiSmsLauncherShortcuts.ACTION_SHORTCUT_REMINDERS,
            TraiSmsLauncherShortcuts.ACTION_SHORTCUT_LOCKED_VAULT -> {
                val shortcutAction = intent.action
                intent.action = null
                return PendingExternalAction(shortcutDestination = shortcutAction)
            }
        }

        val widgetDestExtra = intent.getStringExtra(TraiSmsHomeWidgetProvider.EXTRA_WIDGET_DESTINATION)?.trim()
        if (!widgetDestExtra.isNullOrEmpty()) {
            intent.removeExtra(TraiSmsHomeWidgetProvider.EXTRA_WIDGET_DESTINATION)
            return PendingExternalAction(widgetDestination = widgetDestExtra)
        }

        val scheme = intent.data?.scheme?.lowercase(java.util.Locale.ROOT)
        val isMessagingScheme = scheme in setOf("sms", "smsto", "mms", "mmsto")
        val isMessagingIntent = intent.action == Intent.ACTION_SENDTO ||
            ((intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_VIEW) && isMessagingScheme)
        if (isMessagingIntent) {
            val (uriRecipient, uriBody) = PhoneAndSenderNormalizer.parseMessagingUri(intent.data)
            val recipient = uriRecipient
                .ifEmpty { intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER)?.trim().orEmpty() }
            val body = intent.getStringExtra("sms_body")
                ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: uriBody
                ?: ""
            intent.action = null
            intent.data = null
            intent.removeExtra("sms_body")
            intent.removeExtra(Intent.EXTRA_TEXT)
            intent.removeExtra(Intent.EXTRA_PHONE_NUMBER)
            return PendingExternalAction(
                composeRecipient = recipient,
                composeBody = body
            )
        }

        val shareResult = IncomingShareHandler.consumeIncomingShareIntent(
            intent,
            systemSmsHelper,
            stageAttachments = false
        )
        if (shareResult != null) {
            val shareAction = PendingExternalAction(
                composeRecipient = shareResult.recipient,
                composeBody = shareResult.body,
                isShareTarget = shareResult.isShareTarget,
                sharedAttachments = shareResult.attachments
            )
            if (shareResult.pendingStreamUris.isEmpty()) return shareAction
            // Copying shared files (several photos or a large video) on the UI thread risked an ANR. Stage them on
            // IO in the retained holder (survives rotation) and open the composer once they are ready.
            // Dispatchers.Main (not Main.immediate): if a small file's copy finished before this coroutine suspended,
            // an immediate start would set the staged action synchronously, and the caller's
            // `pendingExternalAction = <this function's null result>` right after would wipe it, so the share
            // opened the inbox instead of the composer. Posting guarantees the action lands after that assignment.
            val holder = pendingActionHolder
            val generation = holder.intentGeneration
            holder.stagingJob = holder.viewModelScope.launch(Dispatchers.Main) {
                val staged = withContext(Dispatchers.IO) {
                    IncomingShareHandler.stageSharedAttachments(
                        shareResult.pendingStreamUris,
                        shareResult.pendingStreamMime,
                        systemSmsHelper
                    )
                }
                val stillCurrent = holder.intentGeneration == generation
                if (stillCurrent && (staged.isNotEmpty() || shareAction.composeBody?.isNotEmpty() == true)) {
                    holder.actionState.value = shareAction.copy(sharedAttachments = staged)
                }
            }
            return null
        }
        return null
    }
}

data class BottomNavDestination(
    val labelRes: Int,
    val route: Any,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val PrimaryBottomDestinations = listOf(
    BottomNavDestination(
        labelRes = R.string.nav_messages,
        route = MessagesRoute,
        selectedIcon = Icons.Filled.ChatBubble,
        unselectedIcon = Icons.Outlined.ChatBubbleOutline,
        testTag = "bottom_nav_messages"
    ),
    BottomNavDestination(
        labelRes = R.string.nav_archive,
        route = ArchiveRoute,
        selectedIcon = Icons.Filled.Archive,
        unselectedIcon = Icons.Outlined.Archive,
        testTag = "bottom_nav_archive"
    ),
    BottomNavDestination(
        labelRes = R.string.nav_trash,
        route = TrashRoute,
        selectedIcon = Icons.Filled.Delete,
        unselectedIcon = Icons.Outlined.DeleteOutline,
        testTag = "bottom_nav_trash"
    ),
    BottomNavDestination(
        labelRes = R.string.nav_backup,
        route = BackupRoute,
        selectedIcon = Icons.Filled.Backup,
        unselectedIcon = Icons.Outlined.Backup,
        testTag = "bottom_nav_backup"
    ),
    BottomNavDestination(
        labelRes = R.string.nav_settings,
        route = SettingsRoute,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "bottom_nav_settings"
    )
)

/**
 * Primary Material 3 Light Composable structure hosting the 4-tab `BottomNavigationBar`
 * (`Messages`, `Archive`, `Backup`, `Settings`) and adaptive `NavigationRail` on tablets.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TraiSmsPrimaryApp(
    activity: ComponentActivity,
    viewModel: MainViewModel,
    pendingExternalAction: PendingExternalAction?,
    onConsumeExternalAction: () -> Unit,
    foregroundEpoch: Int = 0,
    lastBackgroundDurationMillis: Long = Long.MAX_VALUE,
    onRequestDefaultSmsPopup: () -> Unit = {},
    onRequestCompanionPermissionsIfNeeded: () -> Unit = {}
) {
    val isSettingsReady by viewModel.isSettingsReady.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isDefaultSmsApp by viewModel.isDefaultSmsApp.collectAsStateWithLifecycle()
    val showEmulatorDemo by viewModel.showEmulatorDemoOption.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val currentCategoryUnreadOnly by viewModel.currentCategoryUnreadOnly.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchFilter by viewModel.searchFilter.collectAsStateWithLifecycle()
    val activeThreads by viewModel.activeThreads.collectAsStateWithLifecycle()
    val powerSearchThreads by viewModel.powerSearchThreads.collectAsStateWithLifecycle()
    val categoryCounts by viewModel.categoryCounts.collectAsStateWithLifecycle()
    val archivedCount by viewModel.archivedMessageCount.collectAsStateWithLifecycle()
    val totalMessageCount by viewModel.totalMessageCount.collectAsStateWithLifecycle()
    val trashItemCount by viewModel.trashItemCount.collectAsStateWithLifecycle()
    val trashedMessageCount by viewModel.trashedMessageCount.collectAsStateWithLifecycle()
    val activeReminders by viewModel.activeReminders.collectAsStateWithLifecycle()
    val snoozedThreadEntries by viewModel.snoozedThreadEntries.collectAsStateWithLifecycle()
    val needsReplyCandidates by viewModel.needsReplyCandidates.collectAsStateWithLifecycle()
    val txnMoneyStrip by viewModel.txnMoneyStrip.collectAsStateWithLifecycle()
    val svcHubStrip by viewModel.svcHubStrip.collectAsStateWithLifecycle()
    val automationRules by viewModel.automationRules.collectAsStateWithLifecycle()
    val transientNotice by viewModel.transientNotice.collectAsStateWithLifecycle()
    var foregroundDueReminder by remember { mutableStateOf<DueSmsReminderEvent?>(null) }
    var pendingFocusMessage by remember { mutableStateOf<Pair<String, Long>?>(null) }

    LaunchedEffect(Unit) {
        SmsReminderScheduler.dueReminderEvents.collect { event ->
            foregroundDueReminder = event
        }
    }
    val pinnedThreadKeys by viewModel.pinnedThreadKeys.collectAsStateWithLifecycle()
    val senderNicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
    val mutedThreadKeys by viewModel.mutedThreadKeys.collectAsStateWithLifecycle()
    val lockedThreadKeys by viewModel.lockedThreadKeys.collectAsStateWithLifecycle()
    val blockedSenders by viewModel.blockedSenders.collectAsStateWithLifecycle()
    val blockedThreadKeys by viewModel.blockedThreadKeys.collectAsStateWithLifecycle()
    val reported1909MessageIds by viewModel.reported1909MessageIds.collectAsStateWithLifecycle()
    val vipSenders by viewModel.vipSenders.collectAsStateWithLifecycle()
    val vipThreadKeys by viewModel.vipThreadKeys.collectAsStateWithLifecycle()
    val starredMessageIds by viewModel.starredMessageIds.collectAsStateWithLifecycle()
    val activeSimSlots by viewModel.activeSimSlots.collectAsStateWithLifecycle()
    val selectedSubscriptionId by viewModel.selectedSubscriptionId.collectAsStateWithLifecycle()
    val activeRegionBadge by viewModel.activeRegionBadge.collectAsStateWithLifecycle()
    val syncProgress by viewModel.syncProgress.collectAsStateWithLifecycle()
    val isBackupInProgress by viewModel.isBackupInProgress.collectAsStateWithLifecycle()
    val pendingAssignCategory by viewModel.pendingAssignCategory.collectAsStateWithLifecycle()
    val mmsStatusMessage by viewModel.mmsStatusMessage.collectAsStateWithLifecycle()

    var isSessionUnlocked by remember { mutableStateOf(false) }
    var isVaultUnlocked by remember { mutableStateOf(false) }
    var isMoneyBillsUnlocked by remember { mutableStateOf(false) }
    var unlockedSingleThreadKey by remember { mutableStateOf<String?>(null) }
    var pendingChatLockAuth by remember { mutableStateOf<PendingChatLockAuth?>(null) }
    val isDeviceSecure = remember(foregroundEpoch) {
        activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
    }
    val canUseBiometricShortcut = remember(foregroundEpoch) {
        canAuthenticateBiometricOnly(activity)
    }
    LaunchedEffect(foregroundEpoch) {
        viewModel.wakeUpDueSnoozedThreads()
        if (foregroundEpoch > 0) {
            isVaultUnlocked = false
            isMoneyBillsUnlocked = false
            // App Lock grace period: a quick trip out (e.g. to paste an OTP) doesn't demand biometrics again.
            // The Locked Vault and Money & Bills locks above still re-lock every time.
            val graceMillis = settings.appLockGraceMinutes.coerceAtLeast(0) * 60_000L
            if (graceMillis == 0L || lastBackgroundDurationMillis >= graceMillis) {
                isSessionUnlocked = false
            }
            unlockedSingleThreadKey = null
            pendingChatLockAuth = null
        }
    }

    val requestChatLockAuth: (title: String, subtitle: String, onAuthorized: () -> Unit) -> Unit = { title, subtitle, onAuthorized ->
        if (settings.hasCustomChatLockPin()) {
            pendingChatLockAuth = PendingChatLockAuth(
                title = title,
                subtitle = subtitle,
                onAuthorized = onAuthorized
            )
        } else if (isDeviceSecure) {
            launchLockedVaultBiometricUnlock(
                activity = activity,
                title = title,
                subtitle = subtitle
            ) { unlocked ->
                if (unlocked) onAuthorized()
            }
        } else {
            viewModel.postTransientNotice("Set a device screen lock or Custom Lock PIN in Settings first")
        }
    }

    LaunchedEffect(pendingExternalAction, isSettingsReady, settings.appLockEnabled, isSessionUnlocked) {
        if (!isSettingsReady) return@LaunchedEffect
        if (settings.appLockEnabled && !isSessionUnlocked) return@LaunchedEffect
        val assignReq = pendingExternalAction?.assignCategoryRequest ?: return@LaunchedEffect
        viewModel.requestAssignCategory(assignReq)
        if (
            pendingExternalAction.openThreadKey.isNullOrBlank() &&
            pendingExternalAction.composeRecipient == null &&
            pendingExternalAction.composeBody == null &&
            !pendingExternalAction.isShareTarget &&
            pendingExternalAction.sharedAttachments.isEmpty()
        ) {
            onConsumeExternalAction()
        }
    }

    LaunchedEffect(isSettingsReady, settings.appLockEnabled, foregroundEpoch) {
        if (!isSettingsReady) return@LaunchedEffect
        if (settings.appLockEnabled && !isSessionUnlocked) {
            launchNativeBiometricUnlock(activity) { unlocked ->
                isSessionUnlocked = unlocked
            }
        }
    }

    LaunchedEffect(isSettingsReady, settings.appLockEnabled, isSessionUnlocked, foregroundEpoch) {
        if (!isSettingsReady) return@LaunchedEffect
        if (settings.appLockEnabled && !isSessionUnlocked) return@LaunchedEffect
        if (!viewModel.systemSmsHelper.isDefaultSmsApp()) {
            onRequestDefaultSmsPopup()
        }
    }

    LaunchedEffect(isSettingsReady, settings.appLockEnabled, isSessionUnlocked, isDefaultSmsApp) {
        if (!isSettingsReady) return@LaunchedEffect
        if (settings.appLockEnabled && !isSessionUnlocked) return@LaunchedEffect
        if (isDefaultSmsApp) {
            onRequestCompanionPermissionsIfNeeded()
        }
    }

    if (!isSettingsReady) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        )
        return
    }

    if (settings.appLockEnabled && !isSessionUnlocked) {
        AppLockGateScreen(
            onUnlockRequested = {
                launchNativeBiometricUnlock(activity) { unlocked ->
                    isSessionUnlocked = unlocked
                }
            }
        )
        return
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    if (BuildConfig.DEBUG) {
        // Debug builds only: a trail of screen changes, so an intermittent test failure shows how it got there.
        DisposableEffect(navController) {
            val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
                Log.d(NAV_LOG_TAG, "destination ${destination.route}")
            }
            navController.addOnDestinationChangedListener(listener)
            Log.d(NAV_LOG_TAG, "nav controller created")
            onDispose { navController.removeOnDestinationChangedListener(listener) }
        }
    }

    val navigateTopLevel: (Any) -> Unit = { targetRoute ->
        navController.navigate(targetRoute) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(navBackStackEntry, lockedThreadKeys) {
        val dest = navBackStackEntry?.destination ?: return@LaunchedEffect
        val activeDetailKey = if (dest.hasRoute<ThreadDetailRoute>()) {
            runCatching { navBackStackEntry?.toRoute<ThreadDetailRoute>()?.threadKey }.getOrNull()
        } else {
            null
        }
        if (unlockedSingleThreadKey != null && activeDetailKey != unlockedSingleThreadKey) {
            unlockedSingleThreadKey = null
        }
    }

    LaunchedEffect(pendingExternalAction, isSettingsReady, settings.appLockEnabled, isSessionUnlocked) {
        if (!isSettingsReady) return@LaunchedEffect
        if (settings.appLockEnabled && !isSessionUnlocked) return@LaunchedEffect
        val action = pendingExternalAction ?: return@LaunchedEffect
        // BoxWithConstraints composes NavHost during layout; wait until the graph is attached.
        snapshotFlow { navBackStackEntry }.first { it != null }
        if (BuildConfig.DEBUG) Log.d(NAV_LOG_TAG, "external action share=${action.isShareTarget} atts=${action.sharedAttachments.size}")
        if (action.openLockedVault) {
            navController.navigate(LockedVaultRoute) {
                launchSingleTop = true
            }
            onConsumeExternalAction()
        } else if (!action.shortcutDestination.isNullOrBlank()) {
            when (action.shortcutDestination) {
                TraiSmsLauncherShortcuts.ACTION_SHORTCUT_COMPOSE -> {
                    navController.navigate(ComposeSmsRoute()) { launchSingleTop = true }
                }
                TraiSmsLauncherShortcuts.ACTION_SHORTCUT_MONEY_BILLS -> {
                    navController.navigate(MoneyAndBillsRoute) { launchSingleTop = true }
                }
                TraiSmsLauncherShortcuts.ACTION_SHORTCUT_REMINDERS -> {
                    navController.navigate(RemindersRoute) { launchSingleTop = true }
                }
                TraiSmsLauncherShortcuts.ACTION_SHORTCUT_LOCKED_VAULT -> {
                    navController.navigate(LockedVaultRoute) { launchSingleTop = true }
                }
                else -> {
                    navigateTopLevel(MessagesRoute)
                }
            }
            onConsumeExternalAction()
        } else if (!action.openThreadKey.isNullOrBlank()) {
            val deepLockMode = viewModel.lockModeForConversation(action.openThreadKey, lockedThreadKeys, settings)
            if (deepLockMode == ChatLockMode.HIDDEN_VAULT && !isVaultUnlocked) {
                pendingFocusMessage = null
                navController.navigate(LockedVaultRoute) {
                    launchSingleTop = true
                }
            } else {
                pendingFocusMessage = action.focusMessageId?.let { action.openThreadKey to it }
                navController.openThreadDetail(action.openThreadKey)
            }
            onConsumeExternalAction()
        } else if (!action.widgetDestination.isNullOrBlank()) {
            when (action.widgetDestination) {
                TraiSmsHomeWidgetProvider.WIDGET_DEST_REMINDERS -> {
                    navController.navigate(RemindersRoute) { launchSingleTop = true }
                }
                TraiSmsHomeWidgetProvider.WIDGET_DEST_PERSONAL -> {
                    viewModel.selectCategory(SmsCategory.PERSONAL)
                    navigateTopLevel(MessagesRoute)
                }
                else -> {
                    navigateTopLevel(MessagesRoute)
                }
            }
            onConsumeExternalAction()
        } else if (
            action.composeRecipient != null ||
            action.composeBody != null ||
            action.isShareTarget ||
            action.sharedAttachments.isNotEmpty()
        ) {
            val serializedAttachments = if (action.sharedAttachments.isNotEmpty()) {
                Json.encodeToString(ListSerializer(SharedAttachmentDraft.serializer()), action.sharedAttachments)
            } else {
                ""
            }
            navController.navigate(
                ComposeSmsRoute(
                    initialRecipient = action.composeRecipient.orEmpty(),
                    initialBody = action.composeBody.orEmpty(),
                    isFromShareTarget = action.isShareTarget,
                    sharedAttachmentsJson = serializedAttachments
                )
            ) {
                launchSingleTop = true
            }
            onConsumeExternalAction()
        }
    }

    val isTopLevelDestination = currentDestination?.let { dest ->
        dest.hasRoute<MessagesRoute>() ||
            dest.hasRoute<ArchiveRoute>() ||
            dest.hasRoute<TrashRoute>() ||
            dest.hasRoute<BackupRoute>() ||
            dest.hasRoute<SettingsRoute>()
    } ?: true

    val totalUnreadCount = remember(categoryCounts) {
        categoryCounts.values.sumOf { it.unreadCount }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useNavigationRail = maxWidth >= 600.dp

        val safePopBackStack: () -> Unit = {
            if (navController.previousBackStackEntry != null) {
                navController.popBackStack()
            }
        }

        val navHostComposable: @Composable (Modifier) -> Unit = { hostModifier ->
            NavHost(
                navController = navController,
                startDestination = MessagesRoute,
                modifier = hostModifier
            ) {
                composable<MessagesRoute> {
                    MessagesScreen(
                        selectedCategory = selectedCategory,
                        threads = activeThreads,
                        categoryCounts = categoryCounts,
                        totalMessageCount = totalMessageCount,
                        searchQuery = searchQuery,
                        leftSwipeAction = settings.leftSwipeAction,
                        rightSwipeAction = settings.rightSwipeAction,
                        syncProgress = syncProgress,
                        isDefaultSmsApp = isDefaultSmsApp,
                        showSetupBanner = !settings.onboardingDismissed,
                        showEmulatorDemoBanner = showEmulatorDemo,
                        systemSmsHelper = viewModel.systemSmsHelper,
                        onSelectCategory = viewModel::selectCategory,
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onOpenThread = { key ->
                            if (currentDestination?.hasRoute<ThreadDetailRoute>() != true) {
                                val mode = viewModel.lockModeForConversation(key, lockedThreadKeys, settings)
                                if (mode != null && !isVaultUnlocked && unlockedSingleThreadKey != key) {
                                    requestChatLockAuth(
                                        "Unlock conversation",
                                        "Verify identity to open this locked conversation"
                                    ) {
                                        unlockedSingleThreadKey = key
                                        pendingFocusMessage = null
                                        navController.navigate(ThreadDetailRoute(key)) { launchSingleTop = true }
                                    }
                                } else {
                                    pendingFocusMessage = null
                                    navController.navigate(ThreadDetailRoute(key)) { launchSingleTop = true }
                                }
                            }
                        },
                        onOpenCompose = {
                            if (currentDestination?.hasRoute<ComposeSmsRoute>() != true) {
                                navController.navigate(ComposeSmsRoute()) { launchSingleTop = true }
                            }
                        },
                        onOpenOnboardingGuide = {
                            if (currentDestination?.hasRoute<OnboardingRoute>() != true) {
                                navController.navigate(OnboardingRoute) { launchSingleTop = true }
                            }
                        },
                        onDismissSetupBanner = viewModel::dismissOnboarding,
                        onArchiveThread = viewModel::setThreadArchived,
                        onDeleteThread = viewModel::deleteThread,
                        onAssignSenderCategory = viewModel::assignSenderCategory,
                        onDeleteAllInCurrentTab = viewModel::deleteAllInCategory,
                        onRequestCountInCurrentTab = viewModel::countActiveMessagesInCategory,
                        onDeleteAllInApp = viewModel::deleteAllMessagesInApp,
                        onTriggerDeviceSync = viewModel::refreshPermissionsAndSyncIfAuthorized,
                        onSeedDemoInbox = viewModel::seedDemoInbox,
                        showUnreadOnly = currentCategoryUnreadOnly,
                        onToggleCategoryUnreadOnly = viewModel::updateCategoryUnreadOnly,
                        onMarkAllReadInCurrentTab = viewModel::markAllReadInCategory,
                        onOpenStarredVault = {
                            if (currentDestination?.hasRoute<StarredVaultRoute>() != true) {
                                navController.navigate(StarredVaultRoute) { launchSingleTop = true }
                            }
                        },
                        onOpenReminders = {
                            if (currentDestination?.hasRoute<RemindersRoute>() != true) {
                                navController.navigate(RemindersRoute) { launchSingleTop = true }
                            }
                        },
                        activeReminderCount = activeReminders.size,
                        onOpenMoneyAndBills = {
                            if (currentDestination?.hasRoute<MoneyAndBillsRoute>() != true) {
                                navController.navigate(MoneyAndBillsRoute) { launchSingleTop = true }
                            }
                        },
                        txnMoneyStrip = txnMoneyStrip,
                        isMoneyBillsLocked = settings.moneyBillsLockEnabled && isDeviceSecure,
                        onOpenTripsAndParcels = {
                            if (currentDestination?.hasRoute<TripsAndParcelsRoute>() != true) {
                                navController.navigate(TripsAndParcelsRoute) { launchSingleTop = true }
                            }
                        },
                        svcHubStrip = svcHubStrip,
                        onOpenAutomationAndDigest = {
                            if (currentDestination?.hasRoute<AutomationAndDigestRoute>() != true) {
                                navController.navigate(AutomationAndDigestRoute) { launchSingleTop = true }
                            }
                        },
                        onOpenTrash = { navigateTopLevel(TrashRoute) },
                        onOpenLockedVault = {
                            navController.navigate(LockedVaultRoute) { launchSingleTop = true }
                        },
                        onLockConversation = { key, mode ->
                            if (!isDeviceSecure && !settings.hasCustomChatLockPin()) {
                                viewModel.postTransientNotice("Set a device screen lock or Custom Lock PIN in Settings first")
                            } else {
                                viewModel.setConversationLock(key, mode)
                            }
                        },
                        onRemoveConversationLock = { key, senderTitle ->
                            requestChatLockAuth(
                                "Remove lock",
                                "Verify identity to unlock \"$senderTitle\" permanently"
                            ) {
                                viewModel.setConversationLock(key, null)
                                viewModel.postTransientNotice("Removed lock for \"$senderTitle\"")
                            }
                        },
                        onSwitchConversationLockMode = { key, senderTitle, targetMode ->
                            val title = if (targetMode == ChatLockMode.HIDDEN_VAULT) {
                                "Move to Hidden Vault"
                            } else {
                                "Show locked in Inbox"
                            }
                            requestChatLockAuth(
                                title,
                                "Verify identity to update lock mode for \"$senderTitle\""
                            ) {
                                viewModel.setConversationLock(key, targetMode)
                                viewModel.postTransientNotice(
                                    if (targetMode == ChatLockMode.HIDDEN_VAULT) {
                                        "Moved \"$senderTitle\" to Hidden Vault"
                                    } else {
                                        "\"$senderTitle\" now shows locked in Inbox"
                                    }
                                )
                            }
                        },
                        onOpenBlockedAndSpam = {
                            navController.navigate(BlockedAndSpamRoute) { launchSingleTop = true }
                        },
                        isManualQuietModeActive = settings.manualQuietModeEnabled,
                        onDisableManualQuietMode = { viewModel.setManualQuietMode(false) },
                        needsReplyCandidates = needsReplyCandidates,
                        onDismissNeedsReply = viewModel::dismissNeedsReplyMessage,
                        onTogglePinThread = viewModel::togglePinThread,
                        onMarkThreadRead = viewModel::markThreadRead,
                        markOtpReadOnCopy = settings.markOtpReadOnCopy,
                        autoClearOtpClipboard = settings.autoClearOtpClipboard,
                        searchFilter = searchFilter,
                        onSearchFilterChange = viewModel::updateSearchFilter,
                        powerSearchThreads = powerSearchThreads,
                        onSetSenderNickname = viewModel::setSenderNickname,
                        onClearSenderNickname = viewModel::clearSenderNickname,
                        onToggleMuteThread = viewModel::toggleMuteThread,
                        onMuteThreadUntil = viewModel::muteThreadUntil,
                        onRequestExportCategory = viewModel::getExportableMessagesForCategory,
                        onWriteExportToUri = viewModel::writeExportToUri,
                        onShareExport = viewModel::shareExport,
                        onBatchArchiveThreads = viewModel::setThreadsArchived,
                        onBatchDeleteThreads = viewModel::deleteThreads,
                        onBatchMarkThreadsRead = viewModel::markThreadsRead,
                        onBatchAssignCategory = viewModel::assignSendersCategory,
                        onMarkThreadUnread = viewModel::markThreadUnread,
                        onBatchMarkThreadsUnread = viewModel::markThreadsUnread,
                        onMarkAllUnreadInCurrentTab = viewModel::markAllUnreadInCategory,
                        snoozedThreadEntries = snoozedThreadEntries,
                        onSnoozeThread = viewModel::snoozeThread,
                        onUnsnoozeThread = viewModel::unsnoozeThread
                    )
                }

                composable<ArchiveRoute> {
                    val archivedThreads by viewModel.archivedThreads.collectAsStateWithLifecycle()
                    ArchiveScreen(
                        archivedThreads = archivedThreads,
                        onOpenThread = { key ->
                            if (currentDestination?.hasRoute<ThreadDetailRoute>() != true) {
                                pendingFocusMessage = null
                                navController.navigate(ThreadDetailRoute(key)) { launchSingleTop = true }
                            }
                        },
                        onSetThreadArchived = viewModel::setThreadArchived,
                        onSetThreadsArchived = viewModel::setThreadsArchived,
                        onDeleteThreads = viewModel::deleteThreads,
                        onAssignSenderCategory = viewModel::assignSenderCategory,
                        leftSwipeAction = settings.leftSwipeAction,
                        rightSwipeAction = settings.rightSwipeAction,
                        markOtpReadOnCopy = settings.markOtpReadOnCopy,
                        autoClearOtpClipboard = settings.autoClearOtpClipboard,
                        onMarkThreadRead = viewModel::markThreadRead,
                        onMarkThreadUnread = viewModel::markThreadUnread
                    )
                }

                composable<TrashRoute> {
                    val trashItems by viewModel.trashItems.collectAsStateWithLifecycle()
                    TrashScreen(
                        trashItems = trashItems,
                        trashedMessageCount = trashedMessageCount,
                        trashRetentionDays = settings.effectiveTrashAutoDeleteDays(),
                        onRestoreMessage = viewModel::restoreTrashedMessage,
                        onRestoreConversation = viewModel::restoreTrashedConversation,
                        onEmptyTrash = viewModel::emptyTrash
                    )
                }

                composable<BackupRoute> {
                    BackupScreen(
                        settings = settings,
                        totalMessagesInDb = totalMessageCount,
                        isBackupInProgress = isBackupInProgress,
                        onSaveDriveDestination = viewModel::saveDriveDestination,
                        onSaveBackupPassphrase = viewModel::saveBackupPassphrase,
                        onUpdateBackupSchedule = viewModel::updateBackupSchedule,
                        onRunManualBackupNow = viewModel::runManualBackupNow,
                        onRunRestoreFromUri = viewModel::runRestoreFromUri
                    )
                }

                composable<SettingsRoute> {
                    val storageCleanupSummary by viewModel.storageCleanupSummary.collectAsStateWithLifecycle()
                    SettingsScreen(
                        settings = settings,
                        isDefaultSmsApp = isDefaultSmsApp,
                        detectedRegionLabel = activeRegionBadge,
                        totalMessageCount = totalMessageCount,
                        systemSmsHelper = viewModel.systemSmsHelper,
                        onRefreshRoleStatus = viewModel::refreshPermissionsAndSyncIfAuthorized,
                        onUpdatePromoAutoDelete = viewModel::updatePromoAutoDeleteDays,
                        onUpdateLeftSwipeAction = viewModel::updateLeftSwipeAction,
                        onUpdateRightSwipeAction = viewModel::updateRightSwipeAction,
                        onUpdateUnarchiveOnNewSms = viewModel::updateUnarchiveOnNewSms,
                        onUpdateRegionOverride = viewModel::updateRegionOverride,
                        onUpdateBackupSchedule = viewModel::updateBackupSchedule,
                        onNavigateToBackupTab = { navigateTopLevel(BackupRoute) },
                        onUpdateAppLockGraceMinutes = viewModel::updateAppLockGraceMinutes,
                        onToggleAppLock = { enable ->
                            if (enable) {
                                launchNativeBiometricUnlock(activity) { verified ->
                                    if (verified) {
                                        isSessionUnlocked = true
                                        viewModel.updateAppLockEnabled(true)
                                    }
                                }
                            } else {
                                viewModel.updateAppLockEnabled(false)
                            }
                        },
                        onToggleMoneyBillsLock = { enable ->
                            if (!enable && isDeviceSecure) {
                                launchMoneyBillsBiometricUnlock(
                                    activity = activity,
                                    title = "Disable Money & Bills Lock",
                                    subtitle = "Verify identity to turn off Money & Bills biometric protection"
                                ) { verified ->
                                    if (verified) {
                                        viewModel.updateMoneyBillsLockEnabled(false)
                                    }
                                }
                            } else {
                                if (enable) {
                                    isMoneyBillsUnlocked = false
                                }
                                viewModel.updateMoneyBillsLockEnabled(enable)
                            }
                        },
                        onUpdateReminderDestination = viewModel::updateReminderDestination,
                        onRerunCategorization = viewModel::rerunCategorizationOnAll,
                        onDeleteAllMessagesInApp = viewModel::deleteAllMessagesInApp,
                        onUpdateSmsFontSize = viewModel::updateSmsFontSize,
                        onUpdateSmsFontBold = viewModel::updateSmsFontBold,
                        onUpdateOtpAutoDelete = viewModel::updateOtpAutoDeleteDays,
                        onUpdateRcsChatsEnabled = viewModel::updateRcsChatsEnabled,
                        onUpdateAutoDownloadMms = viewModel::updateAutoDownloadMms,
                        onUpdateSendReadReceipts = viewModel::updateSendReadReceipts,
                        onUpdateMergeBrandThreads = viewModel::updateMergeBrandThreadsEnabled,
                        onUpdateSenderBuzzCooldown = viewModel::updateSenderBuzzCooldownEnabled,
                        onUpdateDuplicateSmsCollapse = viewModel::updateDuplicateSmsCollapseEnabled,
                        themeMode = settings.themeMode,
                        onUpdateThemeMode = viewModel::updateThemeMode,
                        onUpdateSectionAutoDelete = viewModel::setSectionAutoDeleteDays,
                        onUpdateTrashAutoDelete = viewModel::setTrashAutoDeleteDays,
                        onUpdateMarkOtpReadOnCopy = viewModel::updateMarkOtpReadOnCopy,
                        onUpdateAutoClearOtpClipboard = viewModel::updateAutoClearOtpClipboard,
                        onUpdateAutoMarkMutedRead = viewModel::updateAutoMarkMutedRead,
                        onUpdateNotificationSwipeMarksRead = viewModel::updateNotificationSwipeMarksRead,
                        onUpdateDeliveryDayCard = viewModel::updateDeliveryDayCardEnabled,
                        onUpdateTravelDayCard = viewModel::updateTravelDayCardEnabled,
                        onUpdateUndoSend = viewModel::updateUndoSendEnabled,
                        onUpdateBirthdayWishes = viewModel::updateBirthdayWishesEnabled,
                        onUpdateAlsoBlockCalls = viewModel::updateAlsoBlockCalls,
                        storageCleanupSummary = storageCleanupSummary,
                        onRequestStorageCleanupSummary = viewModel::refreshStorageCleanupSummary,
                        onTrashOldPromotions = viewModel::trashOldPromotions,
                        onTrashOldOtps = viewModel::trashOldOtps,
                        onOpenConversation = { key -> navController.openThreadDetail(key) },
                        onAddQuickReplyTemplate = viewModel::addQuickReplyTemplate,
                        onUpdateQuickReplyTemplate = viewModel::updateQuickReplyTemplate,
                        onMoveQuickReplyTemplateUp = viewModel::moveQuickReplyTemplateUp,
                        onDeleteQuickReplyTemplate = viewModel::deleteQuickReplyTemplate,
                        onResetQuickReplyTemplates = viewModel::resetQuickReplyTemplates,
                        lockedThreadCount = lockedThreadKeys.size,
                        blockedSenderCount = blockedSenders.size,
                        vipSenderCount = vipSenders.size,
                        onOpenLockedVault = {
                            navController.navigate(LockedVaultRoute) { launchSingleTop = true }
                        },
                        onOpenBlockedAndSpam = {
                            navController.navigate(BlockedAndSpamRoute) { launchSingleTop = true }
                        },
                        onToggleManualQuietMode = viewModel::setManualQuietMode,
                        onUpdateQuietHours = viewModel::updateQuietHoursSettings,
                        onUpdateQuietHoursAllowOtp = viewModel::setQuietHoursAllowOtp,
                        onVerifyChatLockPin = viewModel::verifyCustomChatLockPin,
                        onSaveChatLockPin = { pin -> viewModel.setCustomChatLockPin(pin) },
                        onClearChatLockPin = { viewModel.clearCustomChatLockPin() },
                        onToggleChatLockAllowBiometric = viewModel::setChatLockAllowBiometric,
                        onRequestDeviceLockResetForChatPin = { onVerified ->
                            launchLockedVaultBiometricUnlock(
                                activity = activity,
                                title = "Reset Lock PIN",
                                subtitle = "Verify your device screen lock to remove the Custom Lock PIN"
                            ) { unlocked ->
                                if (unlocked) onVerified()
                            }
                        },
                        chatLockPinLockoutRemainingMillis = viewModel::chatLockPinLockoutRemainingMillis,
                        onRequestDeviceLockForNewChatPin = { onVerified ->
                            launchLockedVaultBiometricUnlock(
                                activity = activity,
                                title = "Set Lock PIN",
                                subtitle = "Verify your device screen lock to set a Custom Lock PIN"
                            ) { unlocked ->
                                if (unlocked) onVerified()
                            }
                        }
                    )
                }

                composable<OnboardingRoute> {
                    BackHandler { safePopBackStack() }
                    OnboardingScreen(
                        systemSmsHelper = viewModel.systemSmsHelper,
                        isDefaultSmsApp = isDefaultSmsApp,
                        showEmulatorDemoSeed = showEmulatorDemo,
                        onRoleOrPermissionsUpdated = {
                            viewModel.refreshPermissionsAndSyncIfAuthorized()
                            if (viewModel.systemSmsHelper.hasReadSmsPermission()) {
                                viewModel.dismissOnboarding()
                                safePopBackStack()
                            }
                        },
                        onSeedDemoInbox = {
                            viewModel.seedDemoInbox()
                            safePopBackStack()
                        },
                        onSkipToInbox = {
                            viewModel.dismissOnboarding()
                            safePopBackStack()
                        }
                    )
                }

                composable<StarredVaultRoute> {
                    val starredMessages by viewModel.starredMessages.collectAsStateWithLifecycle()
                    StarredVaultScreen(
                        starredMessages = starredMessages,
                        onBack = safePopBackStack,
                        onOpenThread = { key ->
                            if (currentDestination?.hasRoute<ThreadDetailRoute>() != true) {
                                pendingFocusMessage = null
                                navController.navigate(ThreadDetailRoute(key)) { launchSingleTop = true }
                            }
                        },
                        onUnstarMessage = { msg ->
                            viewModel.toggleStarMessage(msg.id, msg.threadKey)
                        },
                        nicknamesBySender = senderNicknames,
                        onWriteExportToUri = viewModel::writeExportToUri,
                        onShareExport = viewModel::shareExport
                    )
                }

                composable<RemindersRoute> {
                    RemindersScreen(
                        reminders = activeReminders,
                        onBack = safePopBackStack,
                        onOpenThreadMessage = { key, msgId ->
                            pendingFocusMessage = key to msgId
                            navController.navigate(ThreadDetailRoute(key)) {
                                launchSingleTop = true
                            }
                        },
                        onSnooze15m = { remId -> viewModel.snoozeSmsReminder(remId, 15) },
                        onMarkDone = { remId -> viewModel.completeSmsReminder(remId) },
                        onRescheduleReminder = { rem, newTime, newNote ->
                            viewModel.setSmsReminder(
                                message = com.example.data.db.SmsMessageEntity(
                                    id = rem.messageId,
                                    threadKey = rem.threadKey,
                                    rawAddress = rem.threadKey,
                                    contactName = rem.senderDisplay,
                                    body = rem.messageSnippet,
                                    bodySha256 = "",
                                    timestampMillis = rem.createdAtMillis,
                                    isIncoming = true,
                                    isRead = true,
                                    isArchived = false,
                                    category = SmsCategory.PERSONAL,
                                    confidenceScore = 1.0f,
                                    classificationSource = "REMINDER"
                                ),
                                senderDisplay = rem.senderDisplay,
                                noteText = newNote,
                                remindAtMillis = newTime
                            )
                        },
                        onDeleteReminder = { remId -> viewModel.deleteSmsReminder(remId) },
                        reminderDestination = settings.reminderDestination,
                        onUpdateReminderDestination = viewModel::updateReminderDestination
                    )
                }

                composable<MoneyAndBillsRoute> { entry ->
                    // Collected here, not at the top of the app: the money, subscription and refund analyses (over every
                    // message) then only run while this screen is open, not on every database change everywhere.
                    val moneyRadarSnapshot by viewModel.moneyRadarSnapshot.collectAsStateWithLifecycle()
                    val subscriptionRadarSnapshot by viewModel.subscriptionRadarSnapshot.collectAsStateWithLifecycle()
                    val pendingRefundSnapshot by viewModel.pendingRefundSnapshot.collectAsStateWithLifecycle()
                    val requiresMoneyBillsLock = settings.moneyBillsLockEnabled && isDeviceSecure
                    val entryLifecycleState by entry.lifecycle.currentStateAsState()
                    val isEntryResumed = entryLifecycleState == Lifecycle.State.RESUMED
                    var isExiting by remember(entry.id) { mutableStateOf(false) }
                    var wasUnlockedThisEntry by remember(entry.id, foregroundEpoch) {
                        mutableStateOf(isMoneyBillsUnlocked)
                    }
                    if (isMoneyBillsUnlocked && !wasUnlockedThisEntry) {
                        wasUnlockedThisEntry = true
                    }

                    DisposableEffect(entry.id) {
                        onDispose {
                            val stillOnBackStack = runCatching {
                                navController.getBackStackEntry<MoneyAndBillsRoute>().id == entry.id
                            }.getOrDefault(false)
                            if (!stillOnBackStack) {
                                isMoneyBillsUnlocked = false
                            }
                        }
                    }

                    val exitMoneyAndBills: () -> Unit = {
                        isExiting = true
                        safePopBackStack()
                    }

                    val showUnlockedContent = !requiresMoneyBillsLock ||
                        isMoneyBillsUnlocked ||
                        (isExiting && wasUnlockedThisEntry)

                    if (!showUnlockedContent) {
                        BackHandler(onBack = exitMoneyAndBills)
                        MoneyBillsLockGateScreen(
                            isActiveDestination = isEntryResumed && !isExiting,
                            autoPromptKey = "${entry.id}_$foregroundEpoch",
                            onUnlockRequested = {
                                launchMoneyBillsBiometricUnlock(activity) { unlocked ->
                                    isMoneyBillsUnlocked = unlocked
                                }
                            },
                            onBack = exitMoneyAndBills
                        )
                    } else {
                        BackHandler(onBack = exitMoneyAndBills)
                        val moneyRadarReady by viewModel.moneyRadarReady.collectAsStateWithLifecycle()
                        if (!moneyRadarReady) {
                            AnalysisLoadingBox(testTag = "money_analysis_loading")
                        } else MoneyAndBillsScreen(
                            snapshot = moneyRadarSnapshot,
                            subscriptionSnapshot = subscriptionRadarSnapshot,
                            refundSnapshot = pendingRefundSnapshot,
                            nicknamesBySender = senderNicknames,
                            onBack = exitMoneyAndBills,
                            onSelectPeriod = viewModel::selectMoneyPeriod,
                            onSelectAccount = viewModel::selectMoneyAccount,
                            onOpenThreadMessage = { key, msgId ->
                                pendingFocusMessage = key to msgId
                                navController.navigate(ThreadDetailRoute(key)) {
                                    launchSingleTop = true
                                }
                            },
                            onMarkBillPaid = viewModel::markBillPaid,
                            onMarkBillUnpaid = viewModel::markBillUnpaid,
                            onClearBillOverride = viewModel::clearBillPaymentOverride,
                            onShareSplitSms = { splitBody ->
                                if (currentDestination?.hasRoute<ComposeSmsRoute>() != true) {
                                    navController.navigate(ComposeSmsRoute(initialBody = splitBody)) {
                                        launchSingleTop = true
                                    }
                                }
                            },
                            onSetSmsReminder = viewModel::setSmsReminder,
                            onWriteExportToUri = viewModel::writeExportToUri,
                            reminderDestination = settings.reminderDestination,
                            onUpdateReminderDestination = viewModel::updateReminderDestination,
                            onMarkRefundCredited = viewModel::markRefundCredited,
                            onDismissRefund = viewModel::dismissRefund,
                            onExcludeTransaction = { id -> viewModel.setMoneyTransactionExcluded(id, true) },
                            onRestoreExcludedTransaction = { id -> viewModel.setMoneyTransactionExcluded(id, false) },
                            confirmedUnusualDebitIds = settings.confirmedUnusualDebitIds,
                            onConfirmUnusualDebit = viewModel::confirmUnusualDebit,
                            monthlyBudgets = settings.monthlyBudgets,
                            onSaveMonthlyBudgets = viewModel::saveMonthlyBudgets,
                            notABillRules = settings.notABillRules,
                            onMarkNotABill = viewModel::markNotABill,
                            onForgetNotABill = viewModel::forgetNotABill
                        )
                    }
                }

                composable<TripsAndParcelsRoute> {
                    val tripsAndParcelsSnapshot by viewModel.tripsAndParcelsSnapshot.collectAsStateWithLifecycle()
                    val tripsReady by viewModel.tripsReady.collectAsStateWithLifecycle()
                    if (!tripsReady) {
                        AnalysisLoadingBox(testTag = "trips_analysis_loading")
                    } else TripsAndParcelsScreen(
                        snapshot = tripsAndParcelsSnapshot,
                        nicknamesBySender = senderNicknames,
                        onBack = safePopBackStack,
                        onOpenThreadMessage = { key, msgId ->
                            pendingFocusMessage = key to msgId
                            navController.navigate(ThreadDetailRoute(key)) {
                                launchSingleTop = true
                            }
                        },
                        onMarkParcelDelivered = viewModel::markParcelDelivered,
                        onMarkParcelActive = viewModel::markParcelActive,
                        onClearParcelOverride = viewModel::clearParcelDeliveryOverride,
                        onSetSmsReminder = viewModel::setSmsReminder,
                        onWriteExportToUri = viewModel::writeExportToUri,
                        reminderDestination = settings.reminderDestination,
                        onUpdateReminderDestination = viewModel::updateReminderDestination
                    )
                }

                composable<AutomationAndDigestRoute> {
                    val dailyDigestSummary by viewModel.dailyDigestSummary.collectAsStateWithLifecycle()
                    AutomationAndDigestScreen(
                        rules = automationRules,
                        digestSummary = dailyDigestSummary,
                        dailyDigestEnabled = settings.dailyDigestEnabled,
                        dailyDigestHour = settings.dailyDigestHour,
                        dailyDigestMinute = settings.dailyDigestMinute,
                        appLockEnabled = settings.appLockEnabled,
                        onBack = safePopBackStack,
                        onUpsertRule = viewModel::upsertAutomationRule,
                        onToggleRule = viewModel::setAutomationRuleEnabled,
                        onDeleteRule = viewModel::deleteAutomationRule,
                        onUpdateDailyDigest = viewModel::updateDailyDigest,
                        onSendDigestNow = viewModel::sendDailyDigestPreviewNow,
                        onOpenMoneyAndBills = {
                            navController.navigate(MoneyAndBillsRoute) { launchSingleTop = true }
                        },
                        onOpenTripsAndParcels = {
                            navController.navigate(TripsAndParcelsRoute) { launchSingleTop = true }
                        },
                        onOpenReminders = {
                            navController.navigate(RemindersRoute) { launchSingleTop = true }
                        }
                    )
                }

                composable<LockedVaultRoute> { entry ->
                    val lockedThreads by viewModel.lockedThreads.collectAsStateWithLifecycle()
                    val deviceSecure = remember(foregroundEpoch) {
                        val km = activity.getSystemService(KeyguardManager::class.java)
                        km?.isDeviceSecure == true
                    }
                    val entryLifecycleState by entry.lifecycle.currentStateAsState()
                    val isEntryResumed = entryLifecycleState == Lifecycle.State.RESUMED
                    var isExiting by remember(entry.id) { mutableStateOf(false) }

                    DisposableEffect(entry.id) {
                        onDispose {
                            val stillOnBackStack = runCatching {
                                navController.getBackStackEntry<LockedVaultRoute>().id == entry.id
                            }.getOrDefault(false)
                            if (!stillOnBackStack) {
                                isVaultUnlocked = false
                            }
                        }
                    }

                    val exitLockedVault: () -> Unit = {
                        isExiting = true
                        safePopBackStack()
                    }

                    BackHandler(onBack = exitLockedVault)
                    LockedVaultScreen(
                        lockedThreads = lockedThreads,
                        isUnlocked = isVaultUnlocked,
                        isDeviceSecure = deviceSecure,
                        hasCustomPin = settings.hasCustomChatLockPin(),
                        isActiveDestination = isEntryResumed && !isExiting,
                        onRequestUnlock = {
                            requestChatLockAuth(
                                "Unlock Locked Vault",
                                "Verify identity to view locked conversations"
                            ) {
                                isVaultUnlocked = true
                            }
                        },
                        onOpenThread = { key ->
                            if (navController.currentDestination?.hasRoute<ThreadDetailRoute>() != true) {
                                unlockedSingleThreadKey = key
                                pendingFocusMessage = null
                                navController.navigate(ThreadDetailRoute(key)) { launchSingleTop = true }
                            }
                        },
                        onUnlockThread = { key ->
                            viewModel.setConversationLock(key, null)
                        },
                        onSwitchThreadLockMode = { key, mode ->
                            viewModel.setConversationLock(key, mode)
                        },
                        onBack = exitLockedVault
                    )
                }

                composable<BlockedAndSpamRoute> {
                    val blockedMessages by viewModel.blockedMessages.collectAsStateWithLifecycle()
                    val spam1909Candidates by viewModel.spam1909Candidates.collectAsStateWithLifecycle()
                    val noisySenders by viewModel.noisySenders.collectAsStateWithLifecycle()
                    BlockedAndSpamScreen(
                        blockedSenders = blockedSenders,
                        blockedMessages = blockedMessages,
                        spam1909Candidates = spam1909Candidates,
                        onUnblockSender = { key -> viewModel.unblockSender(key) },
                        onOpenThread = { key ->
                            if (currentDestination?.hasRoute<ThreadDetailRoute>() != true) {
                                pendingFocusMessage = null
                                navController.navigate(ThreadDetailRoute(key)) { launchSingleTop = true }
                            }
                        },
                        onDeleteBlockedThread = { key -> viewModel.deleteThread(key) },
                        onReportBatchTo1909 = viewModel::reportBatchTo1909,
                        reported1909MessageIds = reported1909MessageIds,
                        onMarkReportedTo1909 = viewModel::markReportedTo1909,
                        noisySenders = noisySenders,
                        onNoisySenderAction = viewModel::applyNoisySenderAction,
                        onBack = safePopBackStack
                    )
                    LaunchedEffect(Unit) { viewModel.refreshNoisySenders() }
                }

                // Opening / leaving a chat (the most frequent move) uses a quick fade instead of the 700 ms default,
                // during which both screens are drawn.
                composable<ThreadDetailRoute>(
                    enterTransition = { fadeIn(animationSpec = tween(NAV_FADE_IN_MILLIS)) },
                    exitTransition = { fadeOut(animationSpec = tween(NAV_FADE_OUT_MILLIS)) },
                    popEnterTransition = { fadeIn(animationSpec = tween(NAV_FADE_IN_MILLIS)) },
                    popExitTransition = { fadeOut(animationSpec = tween(NAV_FADE_OUT_MILLIS)) }
                ) { entry ->
                    val lockedThreads by viewModel.lockedThreads.collectAsStateWithLifecycle()
                    val route = entry.toRoute<ThreadDetailRoute>()
                    val activeLockMode = viewModel.lockModeForConversation(route.threadKey, lockedThreadKeys, settings)
                    if (activeLockMode != null && !isVaultUnlocked && unlockedSingleThreadKey != route.threadKey) {
                        val deviceSecure = remember(foregroundEpoch) {
                            val km = activity.getSystemService(KeyguardManager::class.java)
                            km?.isDeviceSecure == true
                        }
                        BackHandler { safePopBackStack() }
                        LockedVaultScreen(
                            lockedThreads = emptyList(),
                            isUnlocked = false,
                            isDeviceSecure = deviceSecure,
                            hasCustomPin = settings.hasCustomChatLockPin(),
                            onRequestUnlock = {
                                requestChatLockAuth(
                                    "Unlock conversation",
                                    "Verify identity to view this locked conversation"
                                ) {
                                    unlockedSingleThreadKey = route.threadKey
                                }
                            },
                            onOpenThread = {},
                            onUnlockThread = {},
                            onBack = safePopBackStack
                        )
                        return@composable
                    }
                    val threadMessagesFlow = remember(route.threadKey) {
                        viewModel.observeThreadMessagesWithAttachments(route.threadKey)
                    }
                    val threadRemindersFlow = remember(route.threadKey) {
                        viewModel.observeThreadReminders(route.threadKey)
                    }
                    val threadMessagesWithAttachments by threadMessagesFlow
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    val threadReminders by threadRemindersFlow
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    val threadMessages = remember(threadMessagesWithAttachments) {
                        threadMessagesWithAttachments.map { it.message }
                    }
                    val attachmentsByMessageId = remember(threadMessagesWithAttachments) {
                        threadMessagesWithAttachments.associate { it.message.id to it.attachments }
                    }
                    val resolvedMemberKeys = remember(route.threadKey, threadMessages) {
                        if (BrandThreadMerger.isMergedBrandThreadKey(route.threadKey)) {
                            threadMessages.map { it.threadKey }.distinct().ifEmpty { listOf(route.threadKey) }
                        } else {
                            listOf(route.threadKey)
                        }
                    }

                    ThreadDetailScreen(
                        threadKey = route.threadKey,
                        messages = threadMessages,
                        onBack = safePopBackStack,
                        onMarkThreadRead = viewModel::markThreadRead,
                        onSendReply = viewModel::sendSms,
                        onDeleteSingleMessage = viewModel::deleteSingleMessage,
                        onToggleArchive = viewModel::setThreadArchived,
                        onAssignCategory = viewModel::assignSenderCategory,
                        onForwardMessage = { forwardedBody ->
                            if (currentDestination?.hasRoute<ComposeSmsRoute>() != true) {
                                navController.navigate(ComposeSmsRoute(initialBody = forwardedBody)) {
                                    launchSingleTop = true
                                }
                            }
                        },
                        attachmentsByMessageId = attachmentsByMessageId,
                        rcsChatsEnabled = settings.rcsChatsEnabled,
                        contactCache = viewModel.contactCache,
                        systemSmsHelper = viewModel.systemSmsHelper,
                        onSendReplyWithQuote = viewModel::sendSmsWithQuote,
                        onSendMmsReply = viewModel::sendMms,
                        onToggleReaction = { msgId, emoji -> viewModel.sendReaction(msgId, emoji) },
                        onDownloadMms = { msgId -> viewModel.downloadPendingMms(msgId) },
                        onRetryMessage = { msgId -> viewModel.retryFailedMessage(msgId) },
                        isPinned = resolvedMemberKeys.any { it in pinnedThreadKeys },
                        onTogglePin = { viewModel.togglePinThread(route.threadKey) },
                        starredMessageIds = starredMessageIds,
                        onToggleStarMessage = { msgId ->
                            val msgThreadKey = threadMessages.firstOrNull { it.id == msgId }?.threadKey ?: route.threadKey
                            viewModel.toggleStarMessage(msgId, msgThreadKey)
                        },
                        activeSimSlots = activeSimSlots,
                        selectedSubscriptionId = selectedSubscriptionId,
                        onSelectSubscriptionId = viewModel::selectSubscriptionId,
                        onMarkMessageRead = viewModel::markMessageAsRead,
                        onMarkThreadUnread = viewModel::markThreadUnread,
                        onMarkMessageUnread = viewModel::markMessageAsUnread,
                        onMarkMessagesUnread = viewModel::markMessagesAsUnread,
                        onSaveAttachmentToUri = viewModel::saveMmsAttachment,
                        markOtpReadOnCopy = settings.markOtpReadOnCopy,
                        autoClearOtpClipboard = settings.autoClearOtpClipboard,
                        customNickname = resolvedMemberKeys.firstNotNullOfOrNull { k ->
                            senderNicknames[PowerSearchMatcher.canonicalKey(k)]
                        } ?: senderNicknames[PowerSearchMatcher.canonicalKey(route.threadKey)],
                        onSetSenderNickname = { nick -> viewModel.setSenderNickname(route.threadKey, nick) },
                        onClearSenderNickname = { viewModel.clearSenderNickname(route.threadKey) },
                        isMuted = resolvedMemberKeys.all { it in mutedThreadKeys },
                        onToggleMute = { viewModel.toggleMuteThread(route.threadKey) },
                        onMuteUntil = { until -> viewModel.muteThreadUntil(route.threadKey, until) },
                        undoSendEnabled = settings.undoSendEnabled,
                        privateNote = settings.conversationNotes[route.threadKey],
                        onSavePrivateNote = { text -> viewModel.savePrivateNote(route.threadKey, text) },
                        findSharedOtpSource = viewModel::findRecentlyReceivedOtpSource,
                        quickReplyTemplates = settings.quickReplyTemplates,
                        onReportDnd1909 = { complaintBody, onResult ->
                            viewModel.sendSms(TraiDndReporter.TRAI_DND_SHORTCODE, complaintBody, onResult)
                        },
                        onWriteExportToUri = viewModel::writeExportToUri,
                        onShareExport = viewModel::shareExport,
                        mmsStatusMessage = mmsStatusMessage,
                        onConsumeMmsStatusMessage = viewModel::clearMmsStatusMessage,
                        onDeleteConversation = { key ->
                            viewModel.deleteThread(key)
                            viewModel.postTransientNotice("Moved to Trash")
                        },
                        onNotifyTransientMessage = viewModel::postTransientNotice,
                        threadReminders = threadReminders,
                        focusMessageId = pendingFocusMessage?.takeIf { it.first == route.threadKey }?.second,
                        onFocusMessageConsumed = {
                            if (pendingFocusMessage?.first == route.threadKey) {
                                pendingFocusMessage = null
                            }
                        },
                        onSetSmsReminder = viewModel::setSmsReminder,
                        onSnoozeSmsReminder = { remId, mins -> viewModel.snoozeSmsReminder(remId, mins) },
                        onCompleteSmsReminder = { remId -> viewModel.completeSmsReminder(remId) },
                        onDeleteSmsReminder = { remId -> viewModel.deleteSmsReminder(remId) },
                        reminderDestination = settings.reminderDestination,
                        onUpdateReminderDestination = viewModel::updateReminderDestination,
                        defaultReplyQuoteMode = settings.replyQuoteMode,
                        onUpdateReplyQuoteMode = viewModel::updateReplyQuoteMode,
                        isLockedInVault = activeLockMode != null,
                        conversationLockMode = activeLockMode,
                        onSetConversationLockMode = { targetMode ->
                            if (targetMode != null) {
                                if (!isDeviceSecure && !settings.hasCustomChatLockPin()) {
                                    viewModel.postTransientNotice("Set a device screen lock or Custom Lock PIN in Settings first")
                                } else {
                                    viewModel.setConversationLock(route.threadKey, targetMode)
                                    unlockedSingleThreadKey = null
                                    viewModel.postTransientNotice(
                                        if (targetMode == ChatLockMode.IN_INBOX) {
                                            "Locked conversation in Inbox"
                                        } else {
                                            "Moved to Hidden Vault"
                                        }
                                    )
                                    safePopBackStack()
                                }
                            } else {
                                viewModel.setConversationLock(route.threadKey, null)
                                viewModel.postTransientNotice("Removed lock — conversation is now unlocked")
                            }
                        },
                        onToggleLockInVault = {
                            if (activeLockMode == null) {
                                if (!isDeviceSecure && !settings.hasCustomChatLockPin()) {
                                    viewModel.postTransientNotice("Set a device screen lock or Custom Lock PIN in Settings first")
                                } else {
                                    viewModel.setConversationLock(route.threadKey, ChatLockMode.HIDDEN_VAULT)
                                    unlockedSingleThreadKey = null
                                    viewModel.postTransientNotice("Moved to Hidden Vault")
                                    safePopBackStack()
                                }
                            } else {
                                viewModel.setConversationLock(route.threadKey, null)
                                viewModel.postTransientNotice("Removed lock — conversation is now unlocked")
                            }
                        },
                        isBlockedSender = resolvedMemberKeys.any { it in blockedThreadKeys },
                        onToggleBlockSender = {
                            val currentlyBlocked = resolvedMemberKeys.any { it in blockedThreadKeys }
                            if (!currentlyBlocked) {
                                val latest = threadMessages.lastOrNull()
                                val addr = latest?.rawAddress ?: route.threadKey
                                val display = senderNicknames[PowerSearchMatcher.canonicalKey(route.threadKey)]
                                    ?: latest?.contactName
                                viewModel.blockSender(route.threadKey, addr, display)
                                viewModel.postTransientNotice("Sender blocked & quarantined")
                                safePopBackStack()
                            } else {
                                viewModel.unblockSender(route.threadKey)
                                viewModel.postTransientNotice("Sender unblocked")
                            }
                        },
                        isVipSender = resolvedMemberKeys.any { it in vipThreadKeys },
                        onToggleVipSender = {
                            val latest = threadMessages.lastOrNull()
                            val display = senderNicknames[PowerSearchMatcher.canonicalKey(route.threadKey)]
                                ?: latest?.contactName
                                ?: latest?.rawAddress
                            viewModel.toggleVipSender(route.threadKey, display) { isNowVip ->
                                viewModel.postTransientNotice(
                                    if (isNowVip) "Marked as VIP (bypasses Quiet Hours)" else "Removed VIP status"
                                )
                            }
                        },
                        onDeleteMultipleMessages = viewModel::deleteSingleMessages,
                        onStarMultipleMessages = { ids -> viewModel.starMessages(ids, route.threadKey) },
                        isMergedBrandThread = BrandThreadMerger.isMergedBrandThreadKey(route.threadKey),
                        duplicateSmsCollapseEnabled = settings.duplicateSmsCollapseEnabled,
                        pinnedMessageIds = settings.pinnedMessagesByThread[route.threadKey].orEmpty(),
                        onTogglePinMessage = { msgId -> viewModel.togglePinMessageInThread(route.threadKey, msgId) }
                    )
                }

                composable<ComposeSmsRoute> { entry ->
                    val allActiveThreads by viewModel.allActiveThreads.collectAsStateWithLifecycle()
                    val route = entry.toRoute<ComposeSmsRoute>()
                    val decodedInitialAttachments = remember(route.sharedAttachmentsJson) {
                        if (route.sharedAttachmentsJson.isBlank()) {
                            emptyList()
                        } else {
                            runCatching {
                                Json.decodeFromString(
                                    ListSerializer(SharedAttachmentDraft.serializer()),
                                    route.sharedAttachmentsJson
                                ).map { it.toPendingMmsAttachment() }
                            }.getOrDefault(emptyList())
                        }
                    }
                    ComposeSmsScreen(
                        initialRecipient = route.initialRecipient,
                        initialBody = route.initialBody,
                        contactCache = viewModel.contactCache,
                        onBack = safePopBackStack,
                        onSendSms = { recipient, body, onResult ->
                            viewModel.sendSms(recipient, body) { res ->
                                onResult(res)
                                res.onSuccess { newThreadKey ->
                                    safePopBackStack()
                                    navController.openThreadDetail(newThreadKey)
                                }
                            }
                        },
                        systemSmsHelper = viewModel.systemSmsHelper,
                        onSendMms = { recipients, body, subject, attachments, onResult ->
                            viewModel.sendMms(recipients, body, subject, attachments) { res ->
                                onResult(res)
                                val targetThreadKey = res.getOrNull()
                                    ?: (res.exceptionOrNull() as? CarrierMmsUnsupportedException)?.threadKey
                                if (!targetThreadKey.isNullOrBlank()) {
                                    safePopBackStack()
                                    navController.openThreadDetail(targetThreadKey)
                                }
                            }
                        },
                        activeSimSlots = activeSimSlots,
                        selectedSubscriptionId = selectedSubscriptionId,
                        onSelectSubscriptionId = viewModel::selectSubscriptionId,
                        initialAttachments = decodedInitialAttachments,
                        recentConversations = if (route.isFromShareTarget) allActiveThreads else emptyList(),
                        isFromShareTarget = route.isFromShareTarget
                    )
                }
            }
        }

        if (useNavigationRail && isTopLevelDestination) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true }
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .consumeWindowInsets(WindowInsets.safeDrawing)
            ) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxHeight()
                        .testTag("primary_navigation_rail")
                ) {
                    Spacer(modifier = Modifier.height(12.dp))
                    PrimaryBottomDestinations.forEach { item ->
                        val selected = isRouteSelected(currentDestination, item.route)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(item.route) },
                            icon = {
                                NavItemBadgedIcon(
                                    item = item,
                                    selected = selected,
                                    totalUnreadCount = totalUnreadCount,
                                    archivedCount = archivedCount,
                                    trashItemCount = trashItemCount
                                )
                            },
                            label = {
                                AutoShrinkText(
                                    text = stringResource(item.labelRes),
                                    style = LocalTextStyle.current
                                )
                            },
                            modifier = Modifier.testTag(item.testTag)
                        )
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                navHostComposable(Modifier.weight(1f))
            }
        } else {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                modifier = Modifier.semantics { testTagsAsResourceId = true },
                bottomBar = {
                    if (isTopLevelDestination) {
                        BottomNavigationBar(
                            currentDestination = currentDestination,
                            totalUnreadCount = totalUnreadCount,
                            archivedCount = archivedCount,
                            trashItemCount = trashItemCount,
                            onNavigate = navigateTopLevel
                        )
                    }
                }
            ) { scaffoldPadding ->
                navHostComposable(
                    Modifier
                        .padding(scaffoldPadding)
                        .consumeWindowInsets(scaffoldPadding)
                )
            }
        }

        pendingChatLockAuth?.let { authReq ->
            ChatLockPinVerifyDialog(
                title = authReq.title,
                subtitle = authReq.subtitle,
                allowBiometricShortcut = settings.chatLockAllowBiometric,
                canUseBiometric = canUseBiometricShortcut,
                onVerifyPin = viewModel::verifyCustomChatLockPin,
                lockoutRemainingMillis = viewModel::chatLockPinLockoutRemainingMillis,
                onRequestBiometricShortcut = {
                    launchBiometricOnlyShortcut(
                        activity = activity,
                        title = authReq.title,
                        subtitle = authReq.subtitle
                    ) { unlocked ->
                        if (unlocked) {
                            pendingChatLockAuth = null
                            authReq.onAuthorized()
                        }
                    }
                },
                onVerified = {
                    pendingChatLockAuth = null
                    authReq.onAuthorized()
                },
                onDismiss = { pendingChatLockAuth = null }
            )
        }

        foregroundDueReminder?.let { dueEvent ->
            InAppDueReminderBanner(
                event = dueEvent,
                onOpenThread = {
                    foregroundDueReminder = null
                    SmsNotificationHelper.cancelSmsReminderNotification(activity, dueEvent.reminderId)
                    pendingFocusMessage = dueEvent.threadKey to dueEvent.messageId
                    navController.openThreadDetail(dueEvent.threadKey)
                },
                onSnooze15m = {
                    foregroundDueReminder = null
                    viewModel.snoozeSmsReminder(dueEvent.reminderId, 15)
                    viewModel.postTransientNotice("Snoozed for 15 minutes")
                },
                onDone = {
                    foregroundDueReminder = null
                    viewModel.completeSmsReminder(dueEvent.reminderId)
                    viewModel.postTransientNotice("Reminder marked done")
                },
                onDismiss = { foregroundDueReminder = null },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        transientNotice?.let { (token, message) ->
            LaunchedEffect(token) {
                delay(2_200L)
                viewModel.clearTransientNotice(token)
            }
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = RoundedCornerShape(24.dp),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // Edge-to-edge: clear the system navigation bar (3-button nav is ~48dp) as well as the bottom nav.
                    .navigationBarsPadding()
                    .padding(bottom = if (isTopLevelDestination && !useNavigationRail) 92.dp else 28.dp)
                    .padding(horizontal = 24.dp)
                    .testTag("transient_notice_pill")
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                )
            }
        }
    }

    pendingAssignCategory?.let { req ->
        MoveSenderCategoryBottomSheet(
            senderTitle = req.senderTitle,
            currentCategory = req.currentCategory,
            onDismiss = viewModel::dismissAssignCategory,
            onConfirm = { chosenCat, saveRule ->
                viewModel.dismissAssignCategory()
                viewModel.assignSenderCategory(
                    threadKey = req.threadKey,
                    senderTitle = req.senderTitle,
                    targetCategory = chosenCat,
                    savePermanentRule = saveRule
                )
                viewModel.selectCategory(chosenCat)
            }
        )
    }
}

/** Below this width five bottom-nav labels at 12sp no longer fit whole ("Messages" ellipsised at 360dp). */
private const val NARROW_NAV_WIDTH_DP = 400
/** Horizontal room a bottom-nav item keeps around its label. */
private val NAV_LABEL_SLOT_PADDING = 12.dp
/** Bottom-nav labels never shrink below this share of their size; past it they are ellipsised. */
private const val MIN_NAV_LABEL_SCALE = 0.6f
internal const val NAV_LOG_TAG = "MySmsNav"
private const val NAV_FADE_IN_MILLIS = 200
private const val NAV_FADE_OUT_MILLIS = 200

@Composable
fun BottomNavigationBar(
    currentDestination: NavDestination?,
    totalUnreadCount: Int,
    archivedCount: Int,
    trashItemCount: Int = 0,
    onNavigate: (Any) -> Unit,
    modifier: Modifier = Modifier
) {
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val isNarrowPhone = screenWidthDp < NARROW_NAV_WIDTH_DP
    val baseNavLabelStyle = if (isNarrowPhone) {
        MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    } else {
        MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp)
    }
    // One size for all five labels: at large font sizes the widest label ("Messages") sets how much they all
    // shrink, so the tabs don't end up in different sizes. AutoShrinkText still guards each label on its own.
    val labels = PrimaryBottomDestinations.map { stringResource(it.labelRes) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val navLabelStyle = remember(labels, baseNavLabelStyle, screenWidthDp, density) {
        val slotWidthPx = with(density) { (screenWidthDp.dp / labels.size - NAV_LABEL_SLOT_PADDING).toPx() }
        val widestPx = labels.maxOf { label ->
            measurer.measure(
                text = label,
                style = baseNavLabelStyle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                maxLines = 1,
                softWrap = false
            ).size.width
        }
        val scale = (slotWidthPx / widestPx).coerceIn(MIN_NAV_LABEL_SCALE, 1f)
        if (scale >= 1f) baseNavLabelStyle else baseNavLabelStyle.copy(fontSize = baseNavLabelStyle.fontSize * scale)
    }
    Column(modifier = modifier) {
        androidx.compose.material3.HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
        )
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.testTag("bottom_navigation_bar")
        ) {
            PrimaryBottomDestinations.forEach { item ->
                val selected = isRouteSelected(currentDestination, item.route)
                NavigationBarItem(
                    selected = selected,
                    onClick = { onNavigate(item.route) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    icon = {
                        NavItemBadgedIcon(
                            item = item,
                            selected = selected,
                            totalUnreadCount = totalUnreadCount,
                            archivedCount = archivedCount,
                            trashItemCount = trashItemCount
                        )
                    },
                    label = {
                        // Five tabs share a phone's width: narrow phones get 11sp with neutral tracking, and at large
                        // font sizes the label shrinks to fit its fifth of the bar instead of showing "Messa…".
                        AutoShrinkText(
                            text = stringResource(item.labelRes),
                            style = navLabelStyle,
                            fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold
                            else androidx.compose.ui.text.font.FontWeight.Medium
                        )
                    },
                    modifier = Modifier.testTag(item.testTag)
                )
            }
        }
    }
}

private fun isRouteSelected(
    destination: NavDestination?,
    route: Any
): Boolean {
    if (destination == null) return false
    return when (route) {
        is MessagesRoute -> destination.hasRoute<MessagesRoute>()
        is ArchiveRoute -> destination.hasRoute<ArchiveRoute>()
        is TrashRoute -> destination.hasRoute<TrashRoute>()
        is BackupRoute -> destination.hasRoute<BackupRoute>()
        is SettingsRoute -> destination.hasRoute<SettingsRoute>()
        else -> false
    }
}

@Composable
private fun NavItemBadgedIcon(
    item: BottomNavDestination,
    selected: Boolean,
    totalUnreadCount: Int,
    archivedCount: Int,
    trashItemCount: Int = 0
) {
    val badgeValue = when (item.route) {
        is MessagesRoute -> totalUnreadCount
        is TrashRoute -> trashItemCount
        else -> 0
    }
    BadgedBox(
        badge = {
            if (badgeValue > 0) {
                Badge {
                    Text(badgeValue.coerceAtMost(99).toString())
                }
            } else if (item.route is ArchiveRoute && archivedCount > 0) {
                // Keep Archive icon uncluttered
            }
        }
    ) {
        Icon(
            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
            contentDescription = stringResource(item.labelRes)
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AppLockGateScreen(onUnlockRequested: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
            .testTag("app_lock_gate_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 420.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Fingerprint,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp)
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.app_locked_title),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.app_locked_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = onUnlockRequested,
                modifier = Modifier
                    .heightIn(min = 50.dp)
                    .testTag("unlock_biometric_button")
            ) {
                Text(stringResource(R.string.unlock_button))
            }
        }
    }
}

/**
 * Native OS Biometric + Device PIN unlock helper running directly on `ComponentActivity`
 * (zero `FragmentActivity` dependency).
 */
private fun launchNativeBiometricUnlock(
    activity: ComponentActivity,
    onResult: (Boolean) -> Unit
) {
    val keyguard = activity.getSystemService(KeyguardManager::class.java)
    if (keyguard?.isDeviceSecure != true) {
        onResult(true)
        return
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val biometricManager = activity.getSystemService(BiometricManager::class.java)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

        if (biometricManager?.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            // OEM biometric stacks can report "unavailable" / vendor errors even with a screen lock set: confirm with
            // the screen lock instead of locking the user out of their own app.
            confirmWithScreenLockOrFail(activity, onResult)
            return
        }

        val hostActivity = activity as? MainActivity
        hostActivity?.isRequestingBiometricPrompt = true
        runCatching {
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle("Unlock MySms")
                .setSubtitle("Verify identity to access encrypted SMS vault")
                .setAllowedAuthenticators(authenticators)
                .build()

            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        onResult(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        if (isUserCancellation(errorCode)) {
                            onResult(false)
                        } else {
                            // Hardware / vendor errors or lockout: fall back to the screen lock.
                            confirmWithScreenLockOrFail(activity, onResult)
                        }
                    }
                }
            )
        }.onFailure {
            hostActivity?.isRequestingBiometricPrompt = false
            confirmWithScreenLockOrFail(activity, onResult)
        }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val hostActivity = activity as? MainActivity
        hostActivity?.isRequestingBiometricPrompt = true
        runCatching {
            @Suppress("DEPRECATION")
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle("Unlock MySms")
                .setSubtitle("Verify identity to access encrypted SMS vault")
                .setDeviceCredentialAllowed(true)
                .build()

            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        onResult(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        if (isUserCancellation(errorCode)) {
                            onResult(false)
                        } else {
                            // Hardware / vendor errors or lockout: fall back to the screen lock.
                            confirmWithScreenLockOrFail(activity, onResult)
                        }
                    }
                }
            )
        }.onFailure {
            hostActivity?.isRequestingBiometricPrompt = false
            confirmWithScreenLockOrFail(activity, onResult)
        }
    } else {
        val host = activity as? MainActivity
        if (host != null) {
            host.launchLegacyDeviceCredentialConfirm(
                title = "Unlock MySms",
                subtitle = "Verify identity to access encrypted SMS vault",
                onResult = onResult
            )
        } else {
            onResult(false)
        }
    }
}

private data class PendingChatLockAuth(
    val title: String,
    val subtitle: String,
    val onAuthorized: () -> Unit
)

private fun canAuthenticateBiometricOnly(activity: ComponentActivity): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
    val biometricManager = activity.getSystemService(BiometricManager::class.java) ?: return false
    val biometricOnly = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.BIOMETRIC_WEAK
    return biometricManager.canAuthenticate(biometricOnly) == BiometricManager.BIOMETRIC_SUCCESS
}

private fun launchBiometricOnlyShortcut(
    activity: ComponentActivity,
    title: String,
    subtitle: String,
    onResult: (Boolean) -> Unit
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !canAuthenticateBiometricOnly(activity)) {
        onResult(false)
        return
    }
    val hostActivity = activity as? MainActivity
    hostActivity?.isRequestingBiometricPrompt = true
    runCatching {
        val biometricOnly = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(biometricOnly)
            .setNegativeButton("Use PIN", ContextCompat.getMainExecutor(activity)) { _, _ ->
                hostActivity?.isRequestingBiometricPrompt = false
                onResult(false)
            }
            .build()

        prompt.authenticate(
            CancellationSignal(),
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    hostActivity?.isRequestingBiometricPrompt = false
                    onResult(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    hostActivity?.isRequestingBiometricPrompt = false
                    onResult(false)
                }
            }
        )
    }.onFailure {
        hostActivity?.isRequestingBiometricPrompt = false
        onResult(false)
    }
}

private fun launchLockedVaultBiometricUnlock(
    activity: ComponentActivity,
    title: String = "Unlock Locked Vault",
    subtitle: String = "Verify identity to view hidden SMS conversations",
    onResult: (Boolean) -> Unit
) {
    val km = activity.getSystemService(KeyguardManager::class.java)
    if (km?.isDeviceSecure != true) {
        onResult(false)
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val biometricManager = activity.getSystemService(BiometricManager::class.java)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

        if (biometricManager?.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            // OEM biometric stacks can report "unavailable" / vendor errors even with a screen lock set: confirm with
            // the screen lock instead of locking the user out of their own app.
            confirmWithScreenLockOrFail(activity, onResult)
            return
        }

        val hostActivity = activity as? MainActivity
        hostActivity?.isRequestingBiometricPrompt = true
        runCatching {
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(authenticators)
                .build()

            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        onResult(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        if (isUserCancellation(errorCode)) {
                            onResult(false)
                        } else {
                            // Hardware / vendor errors or lockout: fall back to the screen lock.
                            confirmWithScreenLockOrFail(activity, onResult)
                        }
                    }
                }
            )
        }.onFailure {
            hostActivity?.isRequestingBiometricPrompt = false
            confirmWithScreenLockOrFail(activity, onResult)
        }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val hostActivity = activity as? MainActivity
        hostActivity?.isRequestingBiometricPrompt = true
        runCatching {
            @Suppress("DEPRECATION")
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setDeviceCredentialAllowed(true)
                .build()

            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        onResult(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        if (isUserCancellation(errorCode)) {
                            onResult(false)
                        } else {
                            // Hardware / vendor errors or lockout: fall back to the screen lock.
                            confirmWithScreenLockOrFail(activity, onResult)
                        }
                    }
                }
            )
        }.onFailure {
            hostActivity?.isRequestingBiometricPrompt = false
            confirmWithScreenLockOrFail(activity, onResult)
        }
    } else {
        val host = activity as? MainActivity
        if (host != null) {
            host.launchLegacyDeviceCredentialConfirm(
                title = title,
                subtitle = subtitle,
                onResult = onResult
            )
        } else {
            onResult(false)
        }
    }
}

@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(text = "Hello $name!", modifier = modifier)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun MoneyBillsLockGateScreen(
    isActiveDestination: Boolean = true,
    autoPromptKey: Any = Unit,
    onUnlockRequested: () -> Unit,
    onBack: () -> Unit
) {
    val currentOnUnlockRequested by rememberUpdatedState(onUnlockRequested)
    var hasAutoPrompted by remember(autoPromptKey) { mutableStateOf(false) }
    LaunchedEffect(isActiveDestination, autoPromptKey) {
        if (isActiveDestination && !hasAutoPrompted) {
            hasAutoPrompted = true
            currentOnUnlockRequested()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = twoLineTopAppBarHeight(),
                title = {
                    Column {
                        AutoShrinkText(
                            text = "Money & Bills",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Biometric or device PIN required",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("money_bills_lock_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        modifier = Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .testTag("money_bills_lock_gate")
    ) { innerPadding ->
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.widthIn(max = 420.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Text(
                        text = "Money & Bills Locked",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Verify with fingerprint, face, or device PIN to view spend insights, bills, and subscriptions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onUnlockRequested,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("unlock_money_bills_button")
                    ) {
                        Text("Unlock Money & Bills")
                    }
                }
            }
        }
    }
}

private fun launchMoneyBillsBiometricUnlock(
    activity: ComponentActivity,
    title: String = "Unlock Money & Bills",
    subtitle: String = "Verify identity to view financial insights & bills",
    onResult: (Boolean) -> Unit
) {
    val km = activity.getSystemService(KeyguardManager::class.java)
    if (km?.isDeviceSecure != true) {
        onResult(false)
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val biometricManager = activity.getSystemService(BiometricManager::class.java)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

        if (biometricManager?.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            // OEM biometric stacks can report "unavailable" / vendor errors even with a screen lock set: confirm with
            // the screen lock instead of locking the user out of their own app.
            confirmWithScreenLockOrFail(activity, onResult)
            return
        }

        val hostActivity = activity as? MainActivity
        hostActivity?.isRequestingBiometricPrompt = true
        runCatching {
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(authenticators)
                .build()

            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        onResult(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        if (isUserCancellation(errorCode)) {
                            onResult(false)
                        } else {
                            // Hardware / vendor errors or lockout: fall back to the screen lock.
                            confirmWithScreenLockOrFail(activity, onResult)
                        }
                    }
                }
            )
        }.onFailure {
            hostActivity?.isRequestingBiometricPrompt = false
            confirmWithScreenLockOrFail(activity, onResult)
        }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val hostActivity = activity as? MainActivity
        hostActivity?.isRequestingBiometricPrompt = true
        runCatching {
            @Suppress("DEPRECATION")
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setDeviceCredentialAllowed(true)
                .build()

            prompt.authenticate(
                CancellationSignal(),
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        onResult(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        hostActivity?.isRequestingBiometricPrompt = false
                        if (isUserCancellation(errorCode)) {
                            onResult(false)
                        } else {
                            // Hardware / vendor errors or lockout: fall back to the screen lock.
                            confirmWithScreenLockOrFail(activity, onResult)
                        }
                    }
                }
            )
        }.onFailure {
            hostActivity?.isRequestingBiometricPrompt = false
            confirmWithScreenLockOrFail(activity, onResult)
        }
    } else {
        val host = activity as? MainActivity
        if (host != null) {
            host.launchLegacyDeviceCredentialConfirm(
                title = title,
                subtitle = subtitle,
                onResult = onResult
            )
        } else {
            onResult(false)
        }
    }
}

/**
 * Opens [threadKey] on top of the back stack. `launchSingleTop` alone ignores route arguments, so opening thread B
 * (from a notification, the reminder banner, or after sending from Compose) while thread A was on top *replaced*
 * A's entry: A's unsent draft was wiped and Back skipped it. Re-opening the thread already on top is a no-op.
 */
internal fun NavController.openThreadDetail(threadKey: String) {
    val top = currentBackStackEntry
    val isSameThreadOnTop = top?.destination?.hasRoute<ThreadDetailRoute>() == true &&
        runCatching { top.toRoute<ThreadDetailRoute>().threadKey }.getOrNull() == threadKey
    if (!isSameThreadOnTop) {
        navigate(ThreadDetailRoute(threadKey))
    }
}

/**
 * Screen-lock (PIN / pattern / password) confirmation when the biometric prompt can't run or fails with a hardware or
 * vendor error. Without it, an OEM biometric stack that misreports "unavailable" left App Lock impossible to open.
 */
private fun confirmWithScreenLockOrFail(activity: ComponentActivity, onResult: (Boolean) -> Unit) {
    val host = activity as? MainActivity
    if (host == null) {
        onResult(false)
        return
    }
    host.isRequestingBiometricPrompt = false
    host.launchLegacyDeviceCredentialConfirm(
        title = "Unlock MySms",
        subtitle = "Enter your screen lock",
        onResult = onResult
    )
}

/** androidx's ERROR_NEGATIVE_BUTTON; the framework BiometricPrompt reports the same code without a named constant. */
private const val BIOMETRIC_ERROR_NEGATIVE_BUTTON = 13

/** The user dismissed the prompt (cancel, back, negative button, timeout): stay locked, no fallback. */
private fun isUserCancellation(errorCode: Int): Boolean =
    errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
        errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED ||
        errorCode == BIOMETRIC_ERROR_NEGATIVE_BUTTON ||
        errorCode == BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT

/** Shown for the moment a screen's analysis (Money, Trips) first runs, instead of a misleading empty state. */
@Composable
private fun AnalysisLoadingBox(testTag: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag(testTag)
    ) {
        CircularProgressIndicator()
    }
}
