package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.ScheduledBackupRecord
import com.example.data.db.ScheduledRepeatRule
import com.example.data.db.ScheduledSmsEntity
import com.example.data.db.ScheduledSmsStatus
import com.example.data.db.TraiSmsDatabase
import com.example.worker.ScheduledSmsWorker
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/**
 * Repeating scheduled SMS (weekly / monthly): occurrence maths, anchored month-ends, skipped missed slots,
 * the worker queueing the next send, and backups from before the feature existed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepeatingScheduledSmsRobolectricTest {

    private val ist: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    private lateinit var db: TraiSmsDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun at(year: Int, month1: Int, day: Int, hour: Int = 9, minute: Int = 0): Long =
        Calendar.getInstance(ist).apply {
            clear()
            set(year, month1 - 1, day, hour, minute, 0)
        }.timeInMillis

    @Test
    fun kindAndNormalize_acceptOnlyKnownRulesAndKeepMonthlyAnchor() {
        assertEquals(ScheduledRepeatRule.NONE, ScheduledRepeatRule.kind(null))
        assertEquals(ScheduledRepeatRule.NONE, ScheduledRepeatRule.kind("daily"))
        assertEquals(ScheduledRepeatRule.WEEKLY, ScheduledRepeatRule.kind(" weekly "))
        assertEquals(ScheduledRepeatRule.MONTHLY, ScheduledRepeatRule.kind("MONTHLY@31"))
        assertEquals("MONTHLY@31", ScheduledRepeatRule.normalize("monthly@31"))
        assertEquals("MONTHLY", ScheduledRepeatRule.normalize("MONTHLY@99"))
        assertEquals(ScheduledRepeatRule.NONE, ScheduledRepeatRule.normalize("garbage"))
        assertEquals("MONTHLY@31", ScheduledRepeatRule.forNewSchedule("MONTHLY", at(2026, 1, 31), ist))
        assertEquals(ScheduledRepeatRule.WEEKLY, ScheduledRepeatRule.forNewSchedule("WEEKLY", at(2026, 1, 31), ist))
    }

    @Test
    fun weekly_nextOccurrenceIsSevenDaysLaterAtSameTime() {
        val first = at(2026, 3, 2, 18, 30)
        val next = ScheduledRepeatRule.nextOccurrenceMillis("WEEKLY", first, first, ist)
        assertEquals(at(2026, 3, 9, 18, 30), next)
    }

    @Test
    fun weekly_skipsMissedOccurrencesInsteadOfSendingABurst() {
        val first = at(2026, 3, 2)
        // Phone was off for three weeks: the next send is the first slot after "now", not three catch-up sends.
        val now = at(2026, 3, 24, 12, 0)
        assertEquals(at(2026, 3, 30), ScheduledRepeatRule.nextOccurrenceMillis("WEEKLY", first, now, ist))
    }

    @Test
    fun monthly_anchoredToThe31st_clampsInShortMonthsWithoutDrifting() {
        val rule = ScheduledRepeatRule.forNewSchedule("MONTHLY", at(2026, 1, 31), ist)
        val feb = ScheduledRepeatRule.nextOccurrenceMillis(rule, at(2026, 1, 31), at(2026, 1, 31), ist)
        assertEquals(at(2026, 2, 28), feb)
        // The February row carries the same anchored rule, so March is back on the 31st.
        val mar = ScheduledRepeatRule.nextOccurrenceMillis(rule, feb!!, feb, ist)
        assertEquals(at(2026, 3, 31), mar)
        val apr = ScheduledRepeatRule.nextOccurrenceMillis(rule, mar!!, mar, ist)
        assertEquals(at(2026, 4, 30), apr)
    }

    @Test
    fun monthly_leapYearFebruaryUsesThe29th() {
        val next = ScheduledRepeatRule.nextOccurrenceMillis("MONTHLY@30", at(2028, 1, 30), at(2028, 1, 30), ist)
        assertEquals(at(2028, 2, 29), next)
    }

    @Test
    fun none_neverRepeats() {
        assertNull(ScheduledRepeatRule.nextOccurrenceMillis("NONE", at(2026, 1, 1), at(2026, 1, 1), ist))
    }

    @Test
    fun worker_queuesNextOccurrenceAfterSendOrFailure_andKeepsSeriesSettings() = runBlocking {
        val dao = db.scheduledSmsDao()
        val first = at(2026, 1, 31)
        val sent = ScheduledSmsEntity(
            id = 7L,
            threadKey = "NUM_9820112233",
            recipientsJson = "[\"+919820112233\"]",
            body = "Rent transferred for this month",
            subscriptionId = 3,
            scheduledAtMillis = first,
            status = ScheduledSmsStatus.SENT,
            repeatRule = "MONTHLY@31"
        )
        dao.insert(sent)

        ScheduledSmsWorker.queueNextRepeat(sent, dao, nowMillis = first + 60_000L)

        val pending = dao.getAll().filter { it.status == ScheduledSmsStatus.PENDING }
        assertEquals(1, pending.size)
        val next = pending.single()
        assertTrue(next.id != sent.id)
        assertEquals(sent.body, next.body)
        assertEquals(sent.recipientsJson, next.recipientsJson)
        assertEquals(3, next.subscriptionId)
        assertEquals("MONTHLY@31", next.repeatRule)
        assertEquals(java.util.TimeZone.getDefault().let { tz ->
            ScheduledRepeatRule.nextOccurrenceMillis("MONTHLY@31", first, first + 60_000L, tz)
        }, next.scheduledAtMillis)

        // A one-off schedule queues nothing.
        val oneOff = sent.copy(id = 8L, repeatRule = ScheduledRepeatRule.NONE)
        ScheduledSmsWorker.queueNextRepeat(oneOff, dao, nowMillis = first + 60_000L)
        assertEquals(1, dao.getAll().count { it.status == ScheduledSmsStatus.PENDING })
    }

    @Test
    fun backupRecordsFromBeforeRepeatsDecodeAsNone() {
        val legacyJson = """
            {"threadKey":"NUM_1","recipientsJson":"[]","body":"hi","subscriptionId":-1,
             "scheduledAtMillis":1,"status":"PENDING","createdAtMillis":1}
        """.trimIndent()
        val record = Json { ignoreUnknownKeys = true }.decodeFromString(ScheduledBackupRecord.serializer(), legacyJson)
        assertEquals(ScheduledRepeatRule.NONE, record.repeatRule)
    }
}
