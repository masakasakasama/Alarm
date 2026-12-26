package com.galaxyalarm

import androidx.room.Room
import com.galaxyalarm.automation.RomancecarAlarmImporter
import com.galaxyalarm.automation.romancecarEventsFromBooking
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.SoundMode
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

/** Switching an alarm between 音あり and 音なし on the edit screen must survive the automatic sync. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SoundSwitchSyncTest {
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

    /** What the edit screen saves after the user moved the draft to [groupId]. */
    private suspend fun saveInGroup(alarmId: Long, groupId: Long) {
        val draft = db.alarmDao().getById(alarmId)!!.copy(groupId = groupId)
            .soundForGroup(repo.getGroups()).copy(enabled = true)
        assertTrue(repo.saveAlarmChecked(draft).scheduled)
    }

    private suspend fun assertOnly(id: Long, mode: SoundMode) {
        val alarm = repo.getAlarms().single()
        assertEquals(id, alarm.id)
        assertEquals(mode, alarm.soundMode)
        assertTrue(alarm.enabled)
        assertTrue(repo.getAllScheduled().any { it.alarmId == id })
    }

    @Test fun aSyncedWakeUpSwitchedToSilentStaysSilentAndOn() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val id = repo.getAlarms().single().id
        saveInGroup(id, repo.ensureSilentGroup())
        sync(wake, now)
        sync(wake, now)
        assertOnly(id, SoundMode.VIBRATE_ONLY)
    }

    @Test fun aSyncedSilentAlarmSwitchedToSoundStaysAudibleAndOn() = runBlocking {
        val now = now(); val deadline = events("deadline", now + 2 * hour, now)
        sync(deadline, now)
        val id = repo.getAlarms().single().id
        saveInGroup(id, repo.addGroup("午前在宅"))
        sync(deadline, now)
        sync(deadline, now)
        assertOnly(id, SoundMode.SOUND)
    }

    @Test fun theNextDaysWakeUpIsStillAudible() = runBlocking {
        val now = now(); val ringAt = now + 2 * hour
        sync(events("wake", ringAt, now), now)
        val id = repo.getAlarms().single().id
        saveInGroup(id, repo.ensureSilentGroup())
        sync(events("wake", ringAt + day, now + day), now + day)
        val wake = repo.getAlarms().single { it.id != id }
        assertEquals(SoundMode.SOUND, wake.soundMode)
        assertTrue(wake.enabled)
        assertTrue(db.alarmDao().getById(id)!!.enabled)
    }

    @Test fun switchingBackToSoundKeepsOneAudibleWakeUp() = runBlocking {
        val now = now(); val wake = events("wake", now + 15 * hour, now)
        sync(wake, now)
        val alarm = repo.getAlarms().single()
        saveInGroup(alarm.id, repo.ensureSilentGroup())
        saveInGroup(alarm.id, alarm.groupId)
        sync(wake, now)
        assertOnly(alarm.id, SoundMode.SOUND)
    }

    @Test fun switchingTheUsersOwnAlarmDoesNotBlockTheSyncedWakeUp() = runBlocking {
        val now = now(); val ringAt = now + 15 * hour
        val clock = Calendar.getInstance().apply { timeInMillis = ringAt }
        val group = db.groupDao().insert(AlarmGroup(name = "起床"))
        val own = repo.saveAlarmChecked(AlarmItem(groupId = group,
            hour = clock.get(Calendar.HOUR_OF_DAY), minute = clock.get(Calendar.MINUTE))).alarmId
        saveInGroup(own, repo.ensureSilentGroup())
        sync(events("wake", ringAt, now), now)
        val wake = repo.getAlarms().single { it.id != own }
        assertEquals(SoundMode.SOUND, wake.soundMode)
        assertTrue(wake.enabled)
    }
}
