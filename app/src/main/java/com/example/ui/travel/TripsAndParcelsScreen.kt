package com.example.ui.travel

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.SmsReminderScheduler
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.travel.ParcelRadarItem
import com.example.domain.travel.ParcelRadarStatus
import com.example.domain.travel.TripOrTicketItem
import com.example.domain.travel.TripOrTicketKind
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.domain.travel.TripsAndParcelsSnapshot
import com.example.data.crypto.ReminderDestination
import com.example.ui.common.ScamLinkConfirmDialog
import com.example.ui.common.SmsReminderDialog
import com.example.ui.common.copyPlainTextToClipboard
import com.example.ui.common.launchLocalCalendarInsert
import com.example.ui.common.openVerifiedHttpUrl
import com.example.ui.common.twoLineTopAppBarHeight
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class RemindTarget(
    val message: SmsMessageEntity,
    val senderDisplay: String,
    val defaultNote: String
)

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalComposeUiApi::class
)
@Composable
fun TripsAndParcelsScreen(
    snapshot: TripsAndParcelsSnapshot,
    nicknamesBySender: Map<String, String> = emptyMap(),
    initialTabIndex: Int = 0,
    onBack: () -> Unit,
    onOpenThreadMessage: (threadKey: String, messageId: Long) -> Unit,
    onMarkParcelDelivered: (messageId: Long, threadKey: String) -> Unit,
    onMarkParcelActive: (messageId: Long, threadKey: String) -> Unit,
    onClearParcelOverride: (messageId: Long) -> Unit,
    onSetSmsReminder: (
        message: SmsMessageEntity,
        senderDisplay: String,
        noteText: String,
        remindAtMillis: Long,
        onComplete: (Result<SmsReminderEntity>) -> Unit
    ) -> Unit = { _, _, _, _, cb -> cb(Result.failure(UnsupportedOperationException("Reminders unavailable"))) },
    onWriteExportToUri: (Uri, ExportFormat, String, List<ExportableMessage>, (Result<Int>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Export unavailable")))
    },
    reminderDestination: ReminderDestination = ReminderDestination.IN_APP,
    onUpdateReminderDestination: (ReminderDestination) -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableIntStateOf(initialTabIndex.coerceIn(0, 1)) }
    var showActiveParcelsOnly by rememberSaveable { mutableStateOf(true) }
    var showUpcomingTripsOnly by rememberSaveable { mutableStateOf(true) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingSaveFormat by remember { mutableStateOf<ExportFormat?>(null) }
    var pendingScamUrl by remember { mutableStateOf<String?>(null) }
    var remindTarget by remember { mutableStateOf<RemindTarget?>(null) }

    fun showNotice(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    fun toExportable(msg: SmsMessageEntity): ExportableMessage = ExportableMessage(
        id = msg.id,
        timestampMillis = msg.timestampMillis,
        rawAddress = msg.rawAddress,
        contactName = msg.contactName,
        nickname = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
            ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)],
        category = msg.category,
        isIncoming = msg.isIncoming,
        extractedOtp = msg.extractedOtp,
        body = msg.body,
        mmsSubject = msg.mmsSubject
    )

    val exportableDossierMessages = remember(snapshot.parcels, snapshot.tripsAndTickets, nicknamesBySender) {
        val seenIds = HashSet<Long>()
        val combined = ArrayList<ExportableMessage>()
        for (trip in snapshot.tripsAndTickets) {
            if (seenIds.add(trip.messageId)) combined.add(toExportable(trip.sourceMessage))
        }
        for (parcel in snapshot.parcels) {
            if (seenIds.add(parcel.messageId)) combined.add(toExportable(parcel.sourceMessage))
        }
        combined
    }

    val exportableUpcomingTripMessages = remember(snapshot.tripsAndTickets, nicknamesBySender) {
        val upcoming = snapshot.tripsAndTickets.filter { it.isUpcoming }
        (if (upcoming.isNotEmpty()) upcoming else snapshot.tripsAndTickets)
            .map { toExportable(it.sourceMessage) }
    }

    val saveExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val format = pendingSaveFormat
        pendingSaveFormat = null
        if (uri == null || format == null) return@rememberLauncherForActivityResult
        onWriteExportToUri(
            uri,
            format,
            "MySms Trips & Parcels Dossier",
            exportableDossierMessages
        ) { result ->
            result.onSuccess { count ->
                showNotice("Saved ${format.extension.uppercase(Locale.US)} dossier ($count items)")
            }.onFailure { err ->
                showNotice("Export failed: ${err.message ?: "Unable to write file"}")
            }
        }
    }

    fun triggerBatchCalendarExport() {
        if (exportableUpcomingTripMessages.isEmpty()) {
            showNotice("No trip or ticket bookings available to export")
            return
        }
        val res = MessageExportEngine.launchOpenInGoogleCalendar(
            context = context,
            fileNamePrefix = "mysms_trips_calendar",
            title = "MySms Trips & Tickets",
            messages = exportableUpcomingTripMessages
        )
        res.onSuccess {
            showNotice("Opened ${exportableUpcomingTripMessages.size} booking(s) in Calendar")
        }.onFailure { err ->
            showNotice(err.message ?: "No calendar app available")
        }
    }

    fun triggerDocsExport() {
        if (exportableDossierMessages.isEmpty()) {
            showNotice("No parcels or trips available to export")
            return
        }
        val res = MessageExportEngine.launchOpenInGoogleDocs(
            context = context,
            fileNamePrefix = "mysms_trips_dossier",
            title = "MySms Trips & Parcels Dossier",
            messages = exportableDossierMessages
        )
        res.onSuccess {
            showNotice("Opened trip & parcel dossier in Google Docs")
        }.onFailure {
            showNotice("No document viewer available on this device")
        }
    }

    fun triggerGmailExport() {
        if (exportableDossierMessages.isEmpty()) {
            showNotice("No parcels or trips available to email")
            return
        }
        val dateFmt = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
        val summaryBody = buildString {
            appendLine("MySms Offline Trips, Parcels & Tickets Summary")
            appendLine("Active Parcels: ${snapshot.stripSummary.activeParcelCount} (${snapshot.stripSummary.outForDeliveryCount} out for delivery)")
            appendLine("Upcoming Trips & Tickets: ${snapshot.stripSummary.upcomingTripCount}")
            if (snapshot.parcels.isNotEmpty()) {
                appendLine()
                appendLine("Parcels:")
                snapshot.parcels.take(10).forEach { parcel ->
                    append("- ${parcel.courierTitle} [${parcelStatusLabel(parcel.status)}]")
                    parcel.awbCode?.let { append(" | AWB: $it") }
                    parcel.deliveryOtp?.let { append(" | OTP: $it") }
                    appendLine()
                }
            }
            if (snapshot.tripsAndTickets.isNotEmpty()) {
                appendLine()
                appendLine("Trips & Tickets:")
                snapshot.tripsAndTickets.take(10).forEach { trip ->
                    append("- ${trip.kind.label}: ${trip.title}")
                    trip.pnrOrCode?.let { append(" | Ref: $it") }
                    trip.eventStartMillis?.let { append(" | ${dateFmt.format(Date(it))}") }
                    appendLine()
                }
            }
        }.trim()
        val stagedHtmlUri = MessageExportEngine.stageExportForShare(
            context = context,
            format = ExportFormat.HTML,
            fileNamePrefix = "mysms_trips_dossier",
            title = "MySms Trips & Parcels Dossier",
            messages = exportableDossierMessages
        ).getOrNull()
        val launched = AppIntegrationHelper.launchEmailStatementViaGmail(
            context = context,
            subject = "MySms Trips & Parcels Dossier",
            bodyText = summaryBody,
            attachmentUri = stagedHtmlUri,
            attachmentMimeType = ExportFormat.HTML.mimeType
        )
        showNotice(
            if (launched) "Opened Gmail with trip & parcel dossier"
            else "No email app available on this device"
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .testTag("trips_and_parcels_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                expandedHeight = twoLineTopAppBarHeight(),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.trips_and_parcels_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "100% offline • SQLCipher vault",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("trips_parcels_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showExportDialog = true },
                        modifier = Modifier.testTag("trips_export_action")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = "Export Trips & Parcels"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                modifier = Modifier.testTag("trips_parcels_tabs")
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "Parcels (${snapshot.parcels.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("trips_tab_parcels")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "Trips & Tickets (${snapshot.tripsAndTickets.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("trips_tab_trips")
                )
            }

            if (selectedTab == 0) {
                ParcelsTabContent(
                    parcels = snapshot.parcels,
                    outTodayCount = snapshot.stripSummary.outForDeliveryCount,
                    showActiveOnly = showActiveParcelsOnly,
                    onToggleFilter = { showActiveParcelsOnly = it },
                    onCopyOtp = { otp ->
                        copyPlainTextToClipboard(context, "Delivery OTP", otp, sensitive = true)
                        showNotice("Copied delivery OTP $otp")
                    },
                    onCopyAwb = { awb ->
                        copyPlainTextToClipboard(context, "Tracking AWB", awb)
                        showNotice("Copied AWB $awb")
                    },
                    onCallAgent = { phone ->
                        val ok = AppIntegrationHelper.launchDialer(context, phone)
                        if (!ok) showNotice("No dialer app available")
                    },
                    onTrackParcel = { parcel ->
                        val url = parcel.trackingUrl ?: return@ParcelsTabContent
                        if (parcel.requiresScamConfirmation) {
                            pendingScamUrl = url
                        } else if (!openVerifiedHttpUrl(context, url)) {
                            showNotice("No browser app available")
                        }
                    },
                    onRemindParcel = { parcel ->
                        remindTarget = RemindTarget(
                            message = parcel.sourceMessage,
                            senderDisplay = parcel.courierTitle,
                            defaultNote = buildString {
                                append("Parcel from ${parcel.courierTitle}")
                                parcel.awbCode?.let { append(" (AWB $it)") }
                                parcel.deliveryOtp?.let { append(" • OTP $it") }
                            }
                        )
                    },
                    onMarkDelivered = { parcel ->
                        onMarkParcelDelivered(parcel.messageId, parcel.threadKey)
                        showNotice("Marked ${parcel.courierTitle} parcel as delivered")
                    },
                    onKeepActive = { parcel ->
                        onMarkParcelActive(parcel.messageId, parcel.threadKey)
                        showNotice("Kept ${parcel.courierTitle} parcel active")
                    },
                    onUndoDelivered = { parcel ->
                        onClearParcelOverride(parcel.messageId)
                        showNotice("Restored ${parcel.courierTitle} parcel to active")
                    },
                    onOpenSms = { parcel ->
                        onOpenThreadMessage(parcel.threadKey, parcel.messageId)
                    }
                )
            } else {
                TripsTicketsTabContent(
                    trips = snapshot.tripsAndTickets,
                    showUpcomingOnly = showUpcomingTripsOnly,
                    onToggleFilter = { showUpcomingTripsOnly = it },
                    onBatchCalendarExport = ::triggerBatchCalendarExport,
                    onBatchDocsExport = ::triggerDocsExport,
                    onCopyCode = { code ->
                        copyPlainTextToClipboard(context, "Booking Reference", code)
                        showNotice("Copied booking ref $code")
                    },
                    onOpenMaps = { location ->
                        val geoUri = TripsAndParcelsEngine.buildGeoMapsUri(location)
                        if (!AppIntegrationHelper.launchOpenInMaps(context, geoUri)) {
                            showNotice("No maps app available")
                        }
                    },
                    onAddCalendar = { trip ->
                        val startMillis = trip.eventStartMillis
                        if (startMillis == null) {
                            showNotice("No scheduled date detected in this booking")
                        } else {
                            val entityKind = when (trip.kind) {
                                TripOrTicketKind.FLIGHT -> SmartEntityKind.FLIGHT_TRAVEL
                                TripOrTicketKind.TRAIN -> SmartEntityKind.TRAIN_IRCTC
                                TripOrTicketKind.HOTEL -> SmartEntityKind.HOTEL_BOOKING
                                TripOrTicketKind.EVENT_TICKET -> SmartEntityKind.MOVIE_EVENT
                                TripOrTicketKind.APPOINTMENT -> SmartEntityKind.APPOINTMENT
                            }
                            val chip = SmartActionChip(
                                kind = entityKind,
                                label = trip.title,
                                calendarTitle = "${trip.kind.label}: ${trip.title}",
                                calendarDescription = trip.sourceMessage.body,
                                eventStartMillis = startMillis,
                                eventEndMillis = trip.eventEndMillis ?: (startMillis + 2L * 60L * 60L * 1000L),
                                eventLocation = trip.locationQuery,
                                reminderMinutes = trip.reminderMinutes ?: 60
                            )
                            if (!launchLocalCalendarInsert(context, chip)) {
                                showNotice("No calendar app available")
                            }
                        }
                    },
                    onRemindTrip = { trip ->
                        remindTarget = RemindTarget(
                            message = trip.sourceMessage,
                            senderDisplay = trip.title,
                            defaultNote = buildString {
                                append("${trip.kind.label}: ${trip.title}")
                                trip.pnrOrCode?.let { append(" (Ref $it)") }
                            }
                        )
                    },
                    onOpenSms = { trip ->
                        onOpenThreadMessage(trip.threadKey, trip.messageId)
                    }
                )
            }
        }
    }

    pendingScamUrl?.let { flaggedUrl ->
        ScamLinkConfirmDialog(
            url = flaggedUrl,
            onDismiss = { pendingScamUrl = null },
            onProceed = { confirmedUrl ->
                pendingScamUrl = null
                if (!openVerifiedHttpUrl(context, confirmedUrl)) {
                    showNotice("No browser app available")
                }
            }
        )
    }

    remindTarget?.let { target ->
        val previewSnippet = SmsReminderScheduler.buildMessageSnippet(
            target.message.body,
            target.message.mmsSubject
        )
        SmsReminderDialog(
            senderDisplay = target.senderDisplay,
            messagePreview = previewSnippet,
            existingReminder = null,
            defaultNote = target.defaultNote,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { remindTarget = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                val savedTarget = target
                remindTarget = null
                val finalNote = noteText.ifBlank { savedTarget.defaultNote }
                onSetSmsReminder(
                    savedTarget.message,
                    savedTarget.senderDisplay,
                    finalNote,
                    remindAtMillis
                ) { result ->
                    if (result.isSuccess && alsoSetClockAlarm) {
                        val label = SmsReminderScheduler.buildReminderSummaryLabel(
                            savedTarget.senderDisplay,
                            previewSnippet,
                            finalNote
                        )
                        SmsReminderScheduler.launchSystemClockAlarm(context, remindAtMillis, label)
                    }
                    result.onSuccess {
                        showNotice("Reminder set for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}")
                    }.onFailure { err ->
                        showNotice("Reminder failed: ${err.message ?: "Unable to save"}")
                    }
                }
            },
            onAddToCalendar = { remindAtMillis, noteText ->
                val finalNote = noteText.ifBlank { target.defaultNote }
                val title = SmsReminderScheduler.buildReminderSummaryLabel(
                    target.senderDisplay,
                    previewSnippet,
                    finalNote
                )
                val desc = SmsReminderScheduler.buildCalendarDescription(
                    target.senderDisplay,
                    previewSnippet,
                    finalNote
                )
                val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                    context = context,
                    title = title,
                    description = desc,
                    startMillis = remindAtMillis
                )
                if (launched) {
                    remindTarget = null
                    showNotice("Opening Calendar for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}")
                }
                launched
            }
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Export Trips & Parcels") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "100% offline exports directly to Google Calendar, Google Docs, Gmail, or local storage.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            triggerBatchCalendarExport()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("trips_export_calendar_button")
                    ) {
                        Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Upcoming Trips to Calendar (.ics)")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            triggerDocsExport()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("trips_export_docs_button")
                    ) {
                        Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Dossier in Google Docs")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            triggerGmailExport()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("trips_export_gmail_button")
                    ) {
                        Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Email Dossier via Gmail")
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                showExportDialog = false
                                if (exportableDossierMessages.isEmpty()) {
                                    showNotice("No parcels or trips to save")
                                } else {
                                    pendingSaveFormat = ExportFormat.PDF
                                    saveExportLauncher.launch(
                                        MessageExportEngine.buildSuggestedFileName(
                                            "mysms_trips_dossier",
                                            ExportFormat.PDF
                                        )
                                    )
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("trips_export_pdf_button")
                        ) {
                            Text("Save PDF")
                        }
                        OutlinedButton(
                            onClick = {
                                showExportDialog = false
                                if (exportableDossierMessages.isEmpty()) {
                                    showNotice("No parcels or trips to save")
                                } else {
                                    pendingSaveFormat = ExportFormat.HTML
                                    saveExportLauncher.launch(
                                        MessageExportEngine.buildSuggestedFileName(
                                            "mysms_trips_dossier",
                                            ExportFormat.HTML
                                        )
                                    )
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("trips_export_html_button")
                        ) {
                            Text("Save HTML")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Close")
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .semantics { testTagsAsResourceId = true }
                .testTag("trips_export_dialog")
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParcelsTabContent(
    parcels: List<ParcelRadarItem>,
    outTodayCount: Int,
    showActiveOnly: Boolean,
    onToggleFilter: (Boolean) -> Unit,
    onCopyOtp: (String) -> Unit,
    onCopyAwb: (String) -> Unit,
    onCallAgent: (String) -> Unit,
    onTrackParcel: (ParcelRadarItem) -> Unit,
    onRemindParcel: (ParcelRadarItem) -> Unit,
    onMarkDelivered: (ParcelRadarItem) -> Unit,
    onKeepActive: (ParcelRadarItem) -> Unit,
    onUndoDelivered: (ParcelRadarItem) -> Unit,
    onOpenSms: (ParcelRadarItem) -> Unit
) {
    val activeCount = remember(parcels) {
        parcels.count { it.status != ParcelRadarStatus.DELIVERED }
    }
    val outCount = outTodayCount
    val deliveredCount = remember(parcels) {
        parcels.count { it.status == ParcelRadarStatus.DELIVERED }
    }
    val visibleParcels = remember(parcels, showActiveOnly) {
        if (showActiveOnly) parcels.filter { it.status != ParcelRadarStatus.DELIVERED }
        else parcels
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("parcels_list"),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "parcels_summary_header") {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                ) {
                    HubMetricCell(
                        label = "Out Today",
                        value = outCount.toString(),
                        accent = MaterialTheme.colorScheme.primary
                    )
                    HubMetricCell(
                        label = "Active",
                        value = activeCount.toString(),
                        accent = MaterialTheme.colorScheme.tertiary
                    )
                    HubMetricCell(
                        label = "Delivered",
                        value = deliveredCount.toString(),
                        accent = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "parcels_filter_row") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = showActiveOnly,
                    onClick = { onToggleFilter(true) },
                    label = { Text("Active ($activeCount)") },
                    modifier = Modifier.testTag("parcels_filter_active")
                )
                FilterChip(
                    selected = !showActiveOnly,
                    onClick = { onToggleFilter(false) },
                    label = { Text("All (${parcels.size})") },
                    modifier = Modifier.testTag("parcels_filter_all")
                )
            }
        }

        if (visibleParcels.isEmpty()) {
            item(key = "parcels_empty") {
                HubEmptyStateCard(
                    icon = Icons.Outlined.LocalShipping,
                    title = if (showActiveOnly && parcels.isNotEmpty()) {
                        "All tracked parcels delivered"
                    } else {
                        "No parcels detected yet"
                    },
                    body = if (showActiveOnly && parcels.isNotEmpty()) {
                        "Switch to All to review previously delivered shipments."
                    } else {
                        "Courier SMS with AWB numbers, delivery OTPs, or out-for-delivery updates appear here automatically — 100% offline."
                    },
                    tag = "trips_parcels_empty_state"
                )
            }
        } else {
            items(visibleParcels, key = { "parcel_${it.messageId}" }) { item ->
                ParcelRadarCard(
                    item = item,
                    onCopyOtp = onCopyOtp,
                    onCopyAwb = onCopyAwb,
                    onCallAgent = onCallAgent,
                    onTrackParcel = onTrackParcel,
                    onRemindParcel = onRemindParcel,
                    onMarkDelivered = onMarkDelivered,
                    onKeepActive = onKeepActive,
                    onUndoDelivered = onUndoDelivered,
                    onOpenSms = onOpenSms
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParcelRadarCard(
    item: ParcelRadarItem,
    onCopyOtp: (String) -> Unit,
    onCopyAwb: (String) -> Unit,
    onCallAgent: (String) -> Unit,
    onTrackParcel: (ParcelRadarItem) -> Unit,
    onRemindParcel: (ParcelRadarItem) -> Unit,
    onMarkDelivered: (ParcelRadarItem) -> Unit,
    onKeepActive: (ParcelRadarItem) -> Unit,
    onUndoDelivered: (ParcelRadarItem) -> Unit,
    onOpenSms: (ParcelRadarItem) -> Unit
) {
    val dateText = remember(item.timestampMillis) {
        SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(item.timestampMillis))
    }
    val (statusContainer, statusContent) = when (item.status) {
        ParcelRadarStatus.OUT_FOR_DELIVERY -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ParcelRadarStatus.IN_TRANSIT -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ParcelRadarStatus.LIKELY_DELIVERED -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ParcelRadarStatus.DELIVERED -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = if (item.status == ParcelRadarStatus.OUT_FOR_DELIVERY) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
        } else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_card_${item.messageId}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocalShipping,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = item.courierTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = dateText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = statusContainer,
                    contentColor = statusContent,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = parcelStatusLabel(item.status),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (item.deliveryOtp != null || item.awbCode != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item.deliveryOtp?.let { otp ->
                        Surface(
                            onClick = { onCopyOtp(otp) },
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("parcel_copy_otp_${item.messageId}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Delivery OTP: $otp",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }
                    }
                    item.awbCode?.let { awb ->
                        Surface(
                            onClick = { onCopyAwb(awb) },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("parcel_copy_awb_${item.messageId}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "AWB $awb",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = item.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (item.status == ParcelRadarStatus.LIKELY_DELIVERED) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Text(
                            text = "Delivery confirmation SMS detected — confirm delivered?",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { onMarkDelivered(item) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("parcel_confirm_delivered_${item.messageId}")
                            ) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Confirm Delivered", style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = { onKeepActive(item) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("parcel_keep_active_${item.messageId}")
                            ) {
                                Text("Keep Active", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item.agentPhone?.let { phone ->
                    OutlinedButton(
                        onClick = { onCallAgent(phone) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("parcel_call_agent_${item.messageId}")
                    ) {
                        Icon(Icons.Outlined.Call, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Call Agent", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (item.trackingUrl != null) {
                    OutlinedButton(
                        onClick = { onTrackParcel(item) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("parcel_track_${item.messageId}")
                    ) {
                        Icon(
                            imageVector = if (item.requiresScamConfirmation) Icons.Outlined.Security else Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (item.requiresScamConfirmation) "Track (Check)" else "Track",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                OutlinedButton(
                    onClick = { onRemindParcel(item) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("parcel_remind_${item.messageId}")
                ) {
                    Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Remind", style = MaterialTheme.typography.labelMedium)
                }
                if (item.status == ParcelRadarStatus.DELIVERED) {
                    OutlinedButton(
                        onClick = { onUndoDelivered(item) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("parcel_toggle_delivered_${item.messageId}")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Undo", style = MaterialTheme.typography.labelMedium)
                    }
                } else if (item.status != ParcelRadarStatus.LIKELY_DELIVERED) {
                    OutlinedButton(
                        onClick = { onMarkDelivered(item) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("parcel_toggle_delivered_${item.messageId}")
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delivered", style = MaterialTheme.typography.labelMedium)
                    }
                }
                TextButton(
                    onClick = { onOpenSms(item) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("parcel_open_sms_${item.messageId}")
                ) {
                    Text("SMS", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripsTicketsTabContent(
    trips: List<TripOrTicketItem>,
    showUpcomingOnly: Boolean,
    onToggleFilter: (Boolean) -> Unit,
    onBatchCalendarExport: () -> Unit,
    onBatchDocsExport: () -> Unit,
    onCopyCode: (String) -> Unit,
    onOpenMaps: (String) -> Unit,
    onAddCalendar: (TripOrTicketItem) -> Unit,
    onRemindTrip: (TripOrTicketItem) -> Unit,
    onOpenSms: (TripOrTicketItem) -> Unit
) {
    val upcomingCount = remember(trips) { trips.count { it.isUpcoming } }
    val visibleTrips = remember(trips, showUpcomingOnly) {
        if (showUpcomingOnly) trips.filter { it.isUpcoming } else trips
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("trips_list"),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "trips_filter_and_batch") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = showUpcomingOnly,
                        onClick = { onToggleFilter(true) },
                        label = { Text("Upcoming ($upcomingCount)") },
                        modifier = Modifier.testTag("trips_filter_upcoming")
                    )
                    FilterChip(
                        selected = !showUpcomingOnly,
                        onClick = { onToggleFilter(false) },
                        label = { Text("All (${trips.size})") },
                        modifier = Modifier.testTag("trips_filter_all")
                    )
                }
                if (trips.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = onBatchCalendarExport,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("trips_quick_calendar_button")
                        ) {
                            Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export to Calendar", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onBatchDocsExport,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("trips_quick_docs_button")
                        ) {
                            Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open in Docs", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        if (visibleTrips.isEmpty()) {
            item(key = "trips_empty") {
                HubEmptyStateCard(
                    icon = Icons.Outlined.Flight,
                    title = if (showUpcomingOnly && trips.isNotEmpty()) {
                        "No upcoming trips or tickets"
                    } else {
                        "No trips or bookings detected"
                    },
                    body = if (showUpcomingOnly && trips.isNotEmpty()) {
                        "Switch to All to review past flights, trains, hotels, and tickets."
                    } else {
                        "Flight PNRs, IRCTC trains, hotel check-ins, movie tickets, and appointments appear here automatically — 100% offline."
                    },
                    tag = "trips_tickets_empty_state"
                )
            }
        } else {
            items(visibleTrips, key = { "trip_${it.messageId}" }) { item ->
                TripOrTicketCard(
                    item = item,
                    onCopyCode = onCopyCode,
                    onOpenMaps = onOpenMaps,
                    onAddCalendar = onAddCalendar,
                    onRemindTrip = onRemindTrip,
                    onOpenSms = onOpenSms
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripOrTicketCard(
    item: TripOrTicketItem,
    onCopyCode: (String) -> Unit,
    onOpenMaps: (String) -> Unit,
    onAddCalendar: (TripOrTicketItem) -> Unit,
    onRemindTrip: (TripOrTicketItem) -> Unit,
    onOpenSms: (TripOrTicketItem) -> Unit
) {
    val whenText = remember(item.eventStartMillis, item.timestampMillis) {
        val targetMillis = item.eventStartMillis ?: item.timestampMillis
        SimpleDateFormat("EEE, dd MMM yyyy • hh:mm a", Locale.getDefault()).format(Date(targetMillis))
    }
    val kindIcon = when (item.kind) {
        TripOrTicketKind.FLIGHT -> Icons.Outlined.Flight
        TripOrTicketKind.TRAIN -> Icons.Outlined.Train
        TripOrTicketKind.HOTEL -> Icons.Outlined.Hotel
        TripOrTicketKind.EVENT_TICKET -> Icons.Outlined.ConfirmationNumber
        TripOrTicketKind.APPOINTMENT -> Icons.Outlined.Event
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = if (item.isUpcoming) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        } else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trip_card_${item.messageId}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(kindIcon, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text(
                            text = item.kind.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Surface(
                    color = if (item.isUpcoming) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (item.isUpcoming) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = if (item.isUpcoming) "Upcoming" else "Past",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = whenText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )

            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = item.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item.pnrOrCode?.let { code ->
                    OutlinedButton(
                        onClick = { onCopyCode(code) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("trip_copy_code_${item.messageId}")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = code,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily)
                        )
                    }
                }
                item.locationQuery?.takeIf { it.isNotBlank() }?.let { loc ->
                    OutlinedButton(
                        onClick = { onOpenMaps(loc) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("trip_open_maps_${item.messageId}")
                    ) {
                        Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Maps", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (item.eventStartMillis != null) {
                    OutlinedButton(
                        onClick = { onAddCalendar(item) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("trip_calendar_${item.messageId}")
                    ) {
                        Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Calendar", style = MaterialTheme.typography.labelMedium)
                    }
                }
                OutlinedButton(
                    onClick = { onRemindTrip(item) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("trip_remind_${item.messageId}")
                ) {
                    Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Remind", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = { onOpenSms(item) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("trip_open_sms_${item.messageId}")
                ) {
                    Text("SMS", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun HubMetricCell(
    label: String,
    value: String,
    accent: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = accent
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HubEmptyStateCard(
    icon: ImageVector,
    title: String,
    body: String,
    tag: String
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun parcelStatusLabel(status: ParcelRadarStatus): String = when (status) {
    ParcelRadarStatus.OUT_FOR_DELIVERY -> "Out for Delivery"
    ParcelRadarStatus.IN_TRANSIT -> "In Transit"
    ParcelRadarStatus.LIKELY_DELIVERED -> "Likely Delivered"
    ParcelRadarStatus.DELIVERED -> "Delivered"
}
