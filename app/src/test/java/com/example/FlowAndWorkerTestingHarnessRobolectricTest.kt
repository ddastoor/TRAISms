package com.example

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.cash.turbine.test
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.worker.OtpCleanupWorker
import com.example.worker.TrashCleanupWorker
import com.example.worker.WorkScheduler
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the upgraded testing infrastructure harnesses:
 * - Cash App Turbine deterministic Kotlin Flow / StateFlow assertions
 * - AndroidX WorkManager Testing (`WorkManagerTestInitHelper` + `TestListenableWorkerBuilder`)
 * - Exported Room v10 KSP JSON schema integrity (`schemas/com.example.data.db.TraiSmsDatabase/10.json`)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FlowAndWorkerTestingHarnessRobolectricTest {

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @After
    fun tearDown() = runBlocking {
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    @Test
    fun turbine_deterministicallyObservesSettingsFlowUpdates() = runBlocking {
        app.container.settingsStore.settingsFlow.test {
            val initial = awaitItem()
            assertEquals(AppSettings.DEFAULT_TRASH_AUTO_DELETE_DAYS, initial.effectiveTrashAutoDeleteDays())

            // App start-up does its own one-off settings writes in the background (e.g. the brand-lock key
            // migration flag); skip such unrelated emissions instead of assuming the next item is ours.
            app.container.settingsStore.setTrashAutoDeleteDays(7)
            var updated = awaitItem()
            while (updated.effectiveTrashAutoDeleteDays() != 7) updated = awaitItem()
            assertEquals(7, updated.effectiveTrashAutoDeleteDays())

            app.container.settingsStore.updateSettings { it.copy(manualQuietModeEnabled = true) }
            var quietOn = awaitItem()
            while (!quietOn.manualQuietModeEnabled) quietOn = awaitItem()
            assertTrue(quietOn.manualQuietModeEnabled)
            assertEquals(7, quietOn.effectiveTrashAutoDeleteDays())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun workManagerTesting_executesTrashAndOtpWorkers_andEnqueuesPeriodicWork() = runBlocking {
        app.container.settingsStore.setTrashAutoDeleteDays(30)
        app.container.settingsStore.setSectionAutoDeleteDays(SmsCategory.OTP, 7)

        val trashWorker = TestListenableWorkerBuilder<TrashCleanupWorker>(context).build()
        val trashResult = trashWorker.doWork()
        assertEquals(ListenableWorker.Result.success(), trashResult)

        val otpWorker = TestListenableWorkerBuilder<OtpCleanupWorker>(context).build()
        val otpResult = otpWorker.doWork()
        assertEquals(ListenableWorker.Result.success(), otpResult)

        val scheduler = WorkScheduler(context)
        scheduler.syncTrashCleanupSchedule(30)
        scheduler.syncOtpCleanupSchedule(7)

        // App start-up schedules the same unique periodic work on a background thread, and the synchronous test
        // executor can be mid-run of that first period when we look: RUNNING is still "scheduled", so accept it.
        val scheduledStates = setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING)
        val wm = WorkManager.getInstance(context)
        val trashInfos = wm.getWorkInfosForUniqueWork(TrashCleanupWorker.UNIQUE_WORK_NAME).get()
        assertTrue(
            "Trash cleanup work states: ${trashInfos.map { it.state }}",
            trashInfos.any { it.state in scheduledStates }
        )

        val otpInfos = wm.getWorkInfosForUniqueWork(OtpCleanupWorker.UNIQUE_WORK_NAME).get()
        assertTrue(
            "OTP cleanup work states: ${otpInfos.map { it.state }}",
            otpInfos.any { it.state in scheduledStates }
        )
    }

    @Test
    fun exportedRoomV10SchemaJson_existsAndMatchesAll15EntitiesAnd31SmsColumns() {
        val candidates = listOf(
            java.io.File("schemas/com.example.data.db.TraiSmsDatabase/10.json"),
            java.io.File("app/schemas/com.example.data.db.TraiSmsDatabase/10.json")
        )
        val schemaFile = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected exported Room v10 schema JSON at app/schemas/", schemaFile)
        val raw = schemaFile!!.readText(Charsets.UTF_8)
        val root = JSONObject(raw)
        val db = root.getJSONObject("database")
        assertEquals(10, db.getInt("version"))

        val entities = db.getJSONArray("entities")
        assertEquals(15, entities.length())

        var smsColumnsCount = -1
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            if (entity.getString("tableName") == "sms_messages") {
                smsColumnsCount = entity.getJSONArray("fields").length()
                break
            }
        }
        assertEquals(31, smsColumnsCount)
    }
}
