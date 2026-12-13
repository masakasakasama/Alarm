package com.galaxyalarm

import androidx.room.Room
import com.galaxyalarm.automation.DeletionResult
import com.galaxyalarm.automation.PointKind
import com.galaxyalarm.automation.RomancecarAlarmImporter
import com.galaxyalarm.automation.RomancecarDirectSyncWorker
import com.galaxyalarm.automation.alarmDeletionsFromFeed
import com.galaxyalarm.automation.pointKindsForDeletion
import com.galaxyalarm.automation.pointRequestBody
import com.galaxyalarm.automation.romancecarEventsFromBooking
import com.galaxyalarm.automation.romancecarStatusNote
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.reliability.PermissionChecker
import com.galaxyalarm.scheduler.AlarmScheduler
import java.util.Calendar
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** [ALARM-DELETE] mails: the alarm for that instant goes off at once, never a new one appears, and it is reported. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class AlarmDeletionTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: AlarmRepository
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        context.getSharedPreferences("romancecar_alarm_slots", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val scheduler = AlarmScheduler(context, db.groupDao(), db.alarmDao(), db.occurrenceDao(),
            db.eventLogDao(), PermissionChecker(context))
        repo = AlarmRepository(db, db.groupDao(), db.alarmDao(), db.occurrenceDao(), db.eventLogDao(), scheduler)
    }
    @After fun tearDown() { db.close() }

    private val hour = 3_600_000L
    private fun now() = (System.currentTimeMillis() / 60_000L) * 60_000L

    /** The feed sends ring time + 3 minutes, because the app rings 3 minutes before it. */
    private fun point(kind: String, ringAt: Long) = JSONObject().put("kind", kind)
        .put("departure_ms", ringAt + 180_000L).put("arrival_ms", ringAt + 180_000L)
        .put("departure_station", "HOTEL TOHKAI").put("station", "無料キャンセル期限")
    private fun events(kind: String, ringAt: Long, now: Long) = romancecarEventsFromBooking(point(kind, ringAt), now)
    private fun deletion(kind: String, ringAt: Long) =
        RomancecarAlarmImporter.Deletion(ringAt + 180_000L, kind, pointKindsForDeletion(kind))
    private fun clock(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }
        .let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }
    private suspend fun armedAt(alarmId: Long, ringAt: Long) =
        repo.getAllScheduled().any { it.alarmId == alarmId && it.snoozeCount == 0 && it.triggerAtMillis == ringAt }

    /** The 12/13 incident: the deadline mail is gone and a delete mail arrives; the alarm goes off in that sync. */
    @Test fun deletedDeadlineIsSwitchedOffAndReported() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events("deadline", ringAt, now), now))
        val alarm = repo.getAlarms().single()
        assertTrue(armedAt(alarm.id, ringAt))
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now, listOf(deletion("deadline", ringAt))))
        assertFalse(db.alarmDao().getById(alarm.id)!!.enabled)
        assertTrue(repo.getAllScheduled().none { it.alarmId == alarm.id })
        assertEquals(listOf("deadline|${ringAt + 180_000L}|${DeletionResult.DISABLED}"),
            RomancecarAlarmImporter.deleteAcks(context))
        // later syncs keep it off and now find nothing armed
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now, listOf(deletion("deadline", ringAt))))
        assertEquals(listOf("deadline|${ringAt + 180_000L}|${DeletionResult.ABSENT}"),
            RomancecarAlarmImporter.deleteAcks(context))
    }

    /** A slot that was already on before the feed used it is never switched off by a plain drop-out; a deletion does it. */
    @Test fun deletionAlsoClearsAnUnclaimedUnnamedSlot() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        val (h, m) = clock(ringAt)
        val group = repo.addGroup("音無し")
        val saved = repo.saveAlarmChecked(AlarmItem(groupId = group, hour = h, minute = m, weekdaysMask = 0,
            soundMode = SoundMode.VIBRATE_ONLY, snoozeEnabled = false))
        assertTrue(saved.scheduled)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events("deadline", ringAt, now), now))
        assertEquals(saved.alarmId, repo.getAlarms().single().id)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now))
        assertTrue("drop-out alone leaves an unclaimed slot on", db.alarmDao().getById(saved.alarmId)!!.enabled)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now, listOf(deletion("deadline", ringAt))))
        assertFalse(db.alarmDao().getById(saved.alarmId)!!.enabled)
        assertEquals(DeletionResult.DISABLED, RomancecarAlarmImporter.deleteAcks(context).single().substringAfterLast('|'))
    }

    @Test fun stillListedRegistrationWinsAndIsReportedAsKept() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        val listed = events("deadline", ringAt, now)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, listed, now))
        assertTrue(RomancecarAlarmImporter.sync(context, repo, listed, now, listOf(deletion("deadline", ringAt))))
        val alarm = repo.getAlarms().single()
        assertTrue(alarm.enabled); assertTrue(armedAt(alarm.id, ringAt))
        assertEquals(DeletionResult.KEPT, RomancecarAlarmImporter.deleteAcks(context).single().substringAfterLast('|'))
    }

    /** An explicit deletion also works in the final 90 seconds, which the plain drop-out leaves alone. */
    @Test fun wakeIsSwitchedOffEvenJustBeforeItRings() = runBlocking {
        val now = now(); val ringAt = now + 10 * 60_000L
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events("wake", ringAt, now), now))
        val alarm = repo.getAlarms().single()
        assertEquals(SoundMode.SOUND, alarm.soundMode)
        val late = ringAt - 60_000L
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), late))
        assertTrue("drop-out keeps an alarm within 90 s", db.alarmDao().getById(alarm.id)!!.enabled)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), late, listOf(deletion("wake", ringAt))))
        assertFalse(db.alarmDao().getById(alarm.id)!!.enabled)
        assertTrue(repo.getAllScheduled().none { it.alarmId == alarm.id })
    }

    @Test fun deletionAloneNeverCreatesAnything() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now,
            listOf(deletion("wake", ringAt), deletion("deadline", ringAt), deletion("any", ringAt + hour))))
        assertTrue(repo.getAlarms().isEmpty())
        assertTrue(repo.getVisibleGroups().isEmpty())
        assertTrue(RomancecarAlarmImporter.deleteAcks(context).all { it.endsWith("|${DeletionResult.ABSENT}") })
        assertEquals(3, RomancecarAlarmImporter.deleteAcks(context).size)
        assertTrue(RomancecarAlarmImporter.pointAcks(context).isEmpty())
    }

    @Test fun namedManualAlarmIsNeverTouched() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        val (h, m) = clock(ringAt)
        val group = repo.addGroup("音無し")
        val saved = repo.saveAlarmChecked(AlarmItem(groupId = group, label = "薬", hour = h, minute = m,
            weekdaysMask = 0, soundMode = SoundMode.VIBRATE_ONLY, snoozeEnabled = false))
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now, listOf(deletion("deadline", ringAt))))
        assertTrue(db.alarmDao().getById(saved.alarmId)!!.enabled)
        assertEquals(DeletionResult.MANUAL, RomancecarAlarmImporter.deleteAcks(context).single().substringAfterLast('|'))
    }

    /** 通知 and 期限 at the same instant share one silent slot: deleting one keeps the slot for the other. */
    @Test fun sharedSlotStaysForTheOtherPurpose() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        val both = events("deadline", ringAt, now) + events("notice", ringAt, now)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, both, now))
        val alarm = repo.getAlarms().single()
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events("notice", ringAt, now), now,
            listOf(deletion("deadline", ringAt))))
        assertTrue(db.alarmDao().getById(alarm.id)!!.enabled)
        assertEquals(DeletionResult.SHARED, RomancecarAlarmImporter.deleteAcks(context).single().substringAfterLast('|'))
    }

    @Test fun feedDeletionsAreValidatedAndRequestDeclaresTheCapability() {
        val now = now()
        val future = now + 2 * hour
        val parsed = alarmDeletionsFromFeed(JSONArray()
            .put(JSONObject().put("kind", "deadline").put("at_ms", future))
            .put(JSONObject().put("kind", "any").put("at_ms", future))
            .put(JSONObject().put("kind", "wake").put("at_ms", now - hour)), now)
        assertEquals(2, parsed.size)
        assertEquals(setOf(PointKind.DEADLINE), parsed[0].kinds)
        assertEquals(PointKind.values().toSet(), parsed[1].kinds)
        assertTrue(alarmDeletionsFromFeed(null, now).isEmpty())
        for (bad in listOf(JSONObject().put("kind", "deadline"), JSONObject().put("kind", "<x>").put("at_ms", future),
            JSONObject().put("kind", "deadline").put("at_ms", -1))) {
            try { alarmDeletionsFromFeed(JSONArray().put(bad), now); fail("malformed deletion must fail the sync") }
            catch (expected: Exception) { }
        }
        val body = JSONObject(pointRequestBody("t", listOf("wake|5"), listOf("deadline|7|disabled")))
        val capabilities = body.getJSONArray("capabilities")
        assertEquals(setOf(RomancecarDirectSyncWorker.POINT_CAPABILITY, RomancecarDirectSyncWorker.DELETE_CAPABILITY),
            (0 until capabilities.length()).map { capabilities.getString(it) }.toSet())
        val ack = body.getJSONArray("delete_ack").getJSONObject(0)
        assertEquals("deadline", ack.getString("kind")); assertEquals(7L, ack.getLong("at_ms"))
        assertEquals("disabled", ack.getString("result"))
        assertEquals(5L, body.getJSONArray("ack").getJSONObject(0).getLong("ring_ms"))
        val note = romancecarStatusNote("x", listOf("deadline|${future}|disabled"))!!
        assertTrue(note.contains("削除") && note.contains("無料キャンセル期限") && note.contains("解除済み"))
        assertNull(romancecarStatusNote(null, emptyList()))
    }
}
