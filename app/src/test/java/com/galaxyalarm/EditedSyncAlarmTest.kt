package com.galaxyalarm

import androidx.room.Room
import com.galaxyalarm.automation.RomancecarAlarmImporter
import com.galaxyalarm.automation.romancecarEventsFromBooking
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.reliability.PermissionChecker
import com.galaxyalarm.scheduler.AlarmScheduler
import com.galaxyalarm.ui.edit.soundForGroup
import java.util.Calendar
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A synced alarm whose time the user edited belongs to the user from then on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class EditedSyncAlarmTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var repo: AlarmRepository

    @Before fun setup() {
        context.getSharedPreferences("romancecar_alarm_slots", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val scheduler = AlarmScheduler(context, db.groupDao(), db.alarmDao(), db.occurrenceDao(),
            db.eventLogDao(), PermissionChecker(context))
        repo = AlarmRepository(db, db.groupDao(), db.alarmDao(), db.occurrenceDao(), db.eventLogDao(), scheduler)
    }
    @After fun tearDown() { db.close() }

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private fun now() = (System.currentTimeMillis() / minute) * minute
    private fun clock(at: Long) = Calendar.getInstance().apply { timeInMillis = at }
        .let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }

    private fun events(kind: String, ringAt: Long, now: Long) = romancecarEventsFromBooking(
        JSONObject().put("kind", kind)
            .put("departure_ms", ringAt + 3 * minute).put("arrival_ms", ringAt + 3 * minute)
            .put("departure_station", "自宅").put("station", "無料キャンセル期限"),
        now,
    )

    private fun train(ringAt: Long) =
        listOf(RomancecarAlarmImporter.Event(ringAt + 3 * minute, "出発駅|E831", true))

    private suspend fun sync(events: List<RomancecarAlarmImporter.Event>, now: Long) =
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))

    /** What the edit screen saves. */
    private suspend fun edit(alarmId: Long, change: (AlarmItem) -> AlarmItem) {
        val draft = change(db.alarmDao().getById(alarmId)!!)
            .soundForGroup(repo.getGroups()).copy(enabled = true)
        assertTrue(repo.saveAlarmChecked(draft).scheduled)
    }

    private suspend fun moveTo(alarmId: Long, ringAt: Long) =
        edit(alarmId) { it.copy(hour = clock(ringAt).first, minute = clock(ringAt).second) }

    private suspend fun assertArmedAt(id: Long, ringAt: Long) {
        val alarm = db.alarmDao().getById(id)!!
        assertEquals(clock(ringAt), alarm.hour to alarm.minute)
        assertTrue(alarm.enabled)
        assertTrue(repo.getAllScheduled().any { it.alarmId == id })
    }

    /** Two syncs after the edit: the edited alarm is the only one and is still armed. */
    private suspend fun assertEditSurvives(events: List<RomancecarAlarmImporter.Event>, ringAt: Long, now: Long) {
        sync(events, now)
        val id = repo.getAlarms().single().id
        val edited = ringAt - 20 * minute
        moveTo(id, edited)
        sync(events, now)
        sync(events, now)
        assertEquals(listOf(id), repo.getAlarms().map { it.id })
        assertArmedAt(id, edited)
    }

    @Test fun anEditedWakeUpKeepsItsNewTime() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour
        assertEditSurvives(events("wake", ringAt, now), ringAt, now)
    }

    @Test fun anEditedSilentDeadlineKeepsItsNewTime() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        assertEditSurvives(events("deadline", ringAt, now), ringAt, now)
    }

    @Test fun anEditedTrainAlarmKeepsItsNewTime() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        val departs = clock(ringAt + 3 * minute)
        db.groupDao().insert(AlarmGroup(name = "ロマ %d:%02d発".format(departs.first, departs.second)))
        assertEditSurvives(train(ringAt), ringAt, now)
    }

    @Test fun anEditedAlarmStaysOnWhenItsBookingDisappears() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour
        sync(events("wake", ringAt, now), now)
        val id = repo.getAlarms().single().id
        moveTo(id, ringAt - 20 * minute)
        sync(emptyList(), now)
        assertArmedAt(id, ringAt - 20 * minute)
    }

    @Test fun theNextDaysBookingAtTheOriginalTimeIsStillRegistered() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        sync(events("wake", ringAt, now), now)
        val id = repo.getAlarms().single().id
        moveTo(id, ringAt - 20 * minute)
        sync(events("wake", ringAt + day, now + day), now + day)
        assertArmedAt(repo.getAlarms().single { it.id != id }.id, ringAt)
        assertArmedAt(id, ringAt - 20 * minute)
    }

    @Test fun editingBackToTheOriginalTimeLeavesOneAlarm() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour; val wake = events("wake", ringAt, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        moveTo(id, ringAt - 20 * minute)
        moveTo(id, ringAt)
        sync(wake, now)
        assertEquals(listOf(id), repo.getAlarms().map { it.id })
        assertArmedAt(id, ringAt)
    }

    @Test fun editingOnlyTheLabelLeavesTheAlarmToTheSync() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        edit(id) { it.copy(label = "早起き") }
        sync(emptyList(), now) // booking cancelled
        assertFalse(db.alarmDao().getById(id)!!.enabled)
    }

    @Test fun editingTheUsersOwnAlarmDoesNotBlockTheSyncedOne() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour
        val group = db.groupDao().insert(AlarmGroup(name = "起床"))
        val own = repo.saveAlarmChecked(AlarmItem(groupId = group,
            hour = clock(ringAt).first, minute = clock(ringAt).second)).alarmId
        moveTo(own, ringAt - 20 * minute)
        sync(events("wake", ringAt, now), now)
        assertArmedAt(repo.getAlarms().single { it.id != own }.id, ringAt)
        assertArmedAt(own, ringAt - 20 * minute)
    }
}
