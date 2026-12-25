package com.galaxyalarm

import androidx.room.Room
import com.galaxyalarm.automation.RomancecarAlarmImporter
import com.galaxyalarm.automation.romancecarEventsFromBooking
import com.galaxyalarm.automation.romancecarStatusNote
import com.galaxyalarm.data.dao.AlarmItemDao
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.OccurrenceStatus
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.data.repo.ManualOffStore
import com.galaxyalarm.reliability.PermissionChecker
import com.galaxyalarm.scheduler.AlarmScheduler
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A manual OFF / delete must win over the automatic sync, for that ring only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class ManualOffSuppressionTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var scheduler: AlarmScheduler
    private lateinit var repo: AlarmRepository

    @Before fun setup() {
        context.getSharedPreferences("romancecar_alarm_slots", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        scheduler = AlarmScheduler(context, db.groupDao(), db.alarmDao(), db.occurrenceDao(),
            db.eventLogDao(), PermissionChecker(context))
        repo = repository(db.alarmDao())
    }
    @After fun tearDown() { db.close() }

    private fun repository(alarmDao: AlarmItemDao) =
        AlarmRepository(db, db.groupDao(), alarmDao, db.occurrenceDao(), db.eventLogDao(), scheduler)

    private val hour = 3_600_000L
    private val day = 24 * hour
    private fun now() = (System.currentTimeMillis() / 60_000L) * 60_000L

    private fun events(kind: String, ringAt: Long, now: Long) = romancecarEventsFromBooking(
        JSONObject().put("kind", kind)
            .put("departure_ms", ringAt + 180_000L).put("arrival_ms", ringAt + 180_000L)
            .put("departure_station", "自宅").put("station", "無料キャンセル期限"),
        now,
    )

    private suspend fun sync(events: List<RomancecarAlarmImporter.Event>, now: Long) =
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))

    private suspend fun assertOff(id: Long) {
        assertFalse(db.alarmDao().getById(id)!!.enabled)
        assertTrue(repo.getAllScheduled().none { it.alarmId == id })
    }

    private suspend fun assertArmed(id: Long) {
        assertTrue(db.alarmDao().getById(id)!!.enabled)
        assertTrue(repo.getAllScheduled().any { it.alarmId == id })
    }

    // ---- the reported bug ----

    @Test fun userOffSurvivesTheNextSync() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        assertTrue(repo.setAlarmEnabled(id, false))
        sync(wake, now)
        sync(wake, now)
        assertOff(id)
        assertTrue(RomancecarAlarmImporter.pointAcks(context).isEmpty())
    }

    @Test fun userOffOfASilentDeadlineSurvivesTheNextSync() = runBlocking {
        val now = now(); val deadline = events("deadline", now + 2 * hour, now)
        sync(deadline, now)
        val id = repo.getAlarms().single().id
        assertTrue(repo.setAlarmEnabled(id, false))
        sync(deadline, now)
        assertOff(id)
    }

    @Test fun deletedAlarmIsNotRecreated() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        repo.deleteAlarm(repo.getAlarms().single())
        sync(wake, now)
        assertTrue(repo.getAlarms().isEmpty())
    }

    @Test fun groupOffSurvivesTheNextSync() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val alarm = repo.getAlarms().single()
        assertTrue(repo.setGroupEnabled(alarm.groupId, false))
        sync(wake, now)
        assertOff(alarm.id)
        assertFalse(db.groupDao().getById(alarm.groupId)!!.enabled)
    }

    @Test fun deletedGroupIsNotRecreated() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        repo.deleteGroup(db.groupDao().getById(repo.getAlarms().single().groupId)!!)
        sync(wake, now)
        assertTrue(repo.getAlarms().isEmpty())
        assertTrue(repo.getVisibleGroups().none { it.name == "起床" })
    }

    @Test fun aSkippedRingIsShownInTheSyncStatus() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour; val wake = events("wake", ringAt, now)
        sync(wake, now)
        assertTrue(RomancecarAlarmImporter.manualSkips(context).isEmpty())
        assertTrue(repo.setAlarmEnabled(repo.getAlarms().single().id, false))
        sync(wake, now)
        assertEquals(listOf(ringAt), RomancecarAlarmImporter.manualSkips(context))
        assertTrue(romancecarStatusNote(null, emptyList(), listOf(ringAt))!!.endsWith("手動OFFのため未登録"))
    }

    @Test fun anOffDuringASyncIsAppliedAfterItAndSticks() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        lateinit var off: Deferred<Boolean>
        repo.withoutUserChanges { // stands for a sync that is still running
            off = CoroutineScope(Dispatchers.Default).async { repo.setAlarmEnabled(id, false) }
            assertNull(withTimeoutOrNull(500L) { off.await() })
            assertTrue(db.alarmDao().getById(id)!!.enabled)
        }
        assertTrue(off.await())
        sync(wake, now)
        assertOff(id)
    }

    @Test fun aSuppressedSlotLeavesItsOtherAlarmsAlone() = runBlocking {
        val now = now(); val deadline = events("deadline", now + 2 * hour, now)
        sync(deadline, now)
        val imported = repo.getAlarms().single()
        val own = repo.saveAlarmChecked(imported.copy(id = 0L, label = "手動"))
        assertTrue(own.scheduled)
        assertTrue(repo.setAlarmEnabled(own.alarmId, false))
        sync(deadline, now)
        assertOff(own.alarmId)
        assertArmed(imported.id)
    }

    // ---- what is recorded ----

    @Test fun theSyncsOwnOffIsNotRecorded() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        sync(emptyList(), now)
        assertTrue(ManualOffStore(context).entries().isEmpty())
    }

    @Test fun repeatingAlarmsAndAlreadyOffAlarmsAreNotRecorded() = runBlocking {
        val group = db.groupDao().insert(AlarmGroup(name = "平日"))
        val id = repo.saveAlarmChecked(AlarmItem(groupId = group, hour = 6, minute = 30, weekdaysMask = 31)).alarmId
        assertTrue(repo.setAlarmEnabled(id, false))
        repo.deleteAlarm(db.alarmDao().getById(id)!!)
        val off = db.alarmDao().insert(AlarmItem(groupId = group, hour = 7, minute = 0, enabled = false))
        assertTrue(repo.setAlarmEnabled(off, false))
        repo.deleteAlarm(db.alarmDao().getById(off)!!)
        assertTrue(ManualOffStore(context).entries().isEmpty())
    }

    @Test fun recordsAreDiscardedOnceTheirRingTimeHasPassed() = runBlocking {
        val now = now(); val store = ManualOffStore(context)
        store.add(ManualOffStore.Entry(1L, "起床", 8, 30, true, now + hour))
        assertEquals(1, store.entries(now).size)
        assertTrue(store.entries(now + 2 * hour).isEmpty())
    }

    // ---- must not suppress too much ----

    @Test fun theSameTimeOnTheNextDayIsStillRegistered() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        sync(events("wake", ringAt, now), now)
        val id = repo.getAlarms().single().id
        assertTrue(repo.setAlarmEnabled(id, false))
        sync(events("wake", ringAt + day, now + day), now + day)
        assertArmed(id)
    }

    @Test fun manualOnClearsTheSuppression() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        assertTrue(repo.setAlarmEnabled(id, false))
        assertTrue(repo.setAlarmEnabled(id, true))
        sync(emptyList(), now) // the sync withdraws it,
        assertOff(id)
        sync(wake, now)        // and may register it again
        assertArmed(id)
    }

    @Test fun groupOnClearsTheSuppression() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val alarm = repo.getAlarms().single()
        assertTrue(repo.setGroupEnabled(alarm.groupId, false))
        assertTrue(repo.setGroupEnabled(alarm.groupId, true))
        sync(emptyList(), now)
        sync(wake, now)
        assertArmed(alarm.id)
    }

    @Test fun savingTheAlarmAgainClearsTheSuppression() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val alarm = repo.getAlarms().single()
        assertTrue(repo.setAlarmEnabled(alarm.id, false))
        assertTrue(repo.saveAlarmChecked(db.alarmDao().getById(alarm.id)!!.copy(enabled = true)).scheduled)
        sync(emptyList(), now)
        sync(wake, now)
        assertArmed(alarm.id)
    }

    @Test fun reRegistrationAfterTheSyncsOwnWithdrawalStillRings() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        sync(emptyList(), now)
        assertOff(id)
        sync(wake, now)
        assertArmed(id)
    }

    @Test fun offDuringASnoozeDoesNotAffectTheNextDay() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val alarm = repo.getAlarms().single()
        // State after a one-time alarm fired and was snoozed: OFF, with only a snooze pending.
        db.occurrenceDao().setStatus(repo.getAllScheduled().single().id, OccurrenceStatus.FIRED, now)
        db.alarmDao().setEnabled(alarm.id, false, now)
        db.occurrenceDao().insertScheduled(alarm.id, alarm.groupId, now + 5 * 60_000L, 1)
        assertTrue(repo.setGroupEnabled(alarm.groupId, false))
        sync(wake, now)
        assertArmed(alarm.id)
    }

    @Test fun turningOffAnotherAlarmAtTheSameTimeDoesNotBlockTheWakeUp() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour
        val clock = Calendar.getInstance().apply { timeInMillis = ringAt }
        val other = db.groupDao().insert(AlarmGroup(name = "午前在宅"))
        val saved = repo.saveAlarmChecked(AlarmItem(groupId = other,
            hour = clock.get(Calendar.HOUR_OF_DAY), minute = clock.get(Calendar.MINUTE)))
        assertTrue(repo.setAlarmEnabled(saved.alarmId, false))
        sync(events("wake", ringAt, now), now)
        assertOff(saved.alarmId)
        assertArmed(repo.getAlarms().single { it.id != saved.alarmId }.id)
    }

    // ---- OFF racing with a reschedule ----

    @Test fun rescheduleDuringOffLeavesNoReservation() = runBlocking {
        val id = savedAlarm()
        var job: Job? = null
        val racing = repository(object : AlarmItemDao by db.alarmDao() {
            override suspend fun setEnabled(id: Long, enabled: Boolean, now: Long) {
                job = startReschedule()
                db.alarmDao().setEnabled(id, enabled, now)
            }
        })
        assertTrue(racing.setAlarmEnabled(id, false))
        job!!.join()
        assertOff(id)
    }

    @Test fun rescheduleDuringGroupOffLeavesNoReservation() = runBlocking {
        val id = savedAlarm()
        var job: Job? = null
        val racing = repository(object : AlarmItemDao by db.alarmDao() {
            override suspend fun setEnabledForGroup(groupId: Long, enabled: Boolean, now: Long) {
                job = startReschedule()
                db.alarmDao().setEnabledForGroup(groupId, enabled, now)
            }
        })
        assertTrue(racing.setGroupEnabled(db.alarmDao().getById(id)!!.groupId, false))
        job!!.join()
        assertOff(id)
    }

    private suspend fun savedAlarm(): Long {
        val group = db.groupDao().insert(AlarmGroup(name = "手動"))
        return repo.saveAlarmChecked(AlarmItem(groupId = group, hour = 6, minute = 30)).alarmId
    }

    /** Gives the reschedule every chance to run in the middle of the OFF. */
    private suspend fun startReschedule(): Job {
        val job = CoroutineScope(Dispatchers.Default).launch { scheduler.rescheduleAll("race") }
        withTimeoutOrNull(2_000L) { job.join() }
        return job
    }
}
