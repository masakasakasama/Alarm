package com.galaxyalarm

import androidx.room.Room
import com.galaxyalarm.automation.PointKind
import com.galaxyalarm.automation.RomancecarAlarmImporter
import com.galaxyalarm.automation.romancecarEventsFromBooking
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.reliability.PermissionChecker
import com.galaxyalarm.scheduler.AlarmScheduler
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

/** Purpose decides sound: 起床 / 重要 ring, 通知 / 期限 vibrate; the feed route never does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class RomancecarPointAlarmTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: AlarmRepository

    @Before fun setup() {
        val context = RuntimeEnvironment.getApplication()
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
        .put("departure_station", "自宅").put("station", "無料キャンセル期限")

    @Test fun wakeRegistersAnAudibleAlarmBeyondTheTwelveHourWindow() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val now = now(); val ringAt = now + 15 * hour
        val events = romancecarEventsFromBooking(point("wake", ringAt), now)
        assertEquals(PointKind.WAKE, events.single().kind)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))
        val group = repo.getVisibleGroups().single { it.name == "起床" }
        val alarm = db.alarmDao().getByGroup(group.id).single()
        assertEquals(SoundMode.SOUND, alarm.soundMode)
        assertTrue(alarm.enabled); assertTrue(alarm.snoozeEnabled); assertEquals(0, alarm.weekdaysMask)
        assertEquals(ringAt, repo.getAllScheduled().single { it.alarmId == alarm.id }.triggerAtMillis)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))
        assertEquals(1, db.alarmDao().getByGroup(group.id).size)
        assertTrue(repo.getVisibleGroups().none { it.name == "音無し" })
    }

    @Test fun deadlineKeepsItsTwelveHourWindowAndStaysSilent() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val now = now()
        assertTrue(RomancecarAlarmImporter.sync(context, repo,
            romancecarEventsFromBooking(point("deadline", now + 15 * hour), now), now))
        assertTrue(repo.getAlarms().isEmpty())
        assertTrue(RomancecarAlarmImporter.sync(context, repo,
            romancecarEventsFromBooking(point("deadline", now + 2 * hour), now), now))
        assertEquals(SoundMode.VIBRATE_ONLY, repo.getAlarms().single().soundMode)
    }

    @Test fun unknownKindFailsLoudInsteadOfStayingSilent() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val now = now()
        val events = romancecarEventsFromBooking(point("typo", now + 3 * hour), now)
        assertTrue(events.single().kindFallback)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))
        assertEquals(SoundMode.SOUND, repo.getAlarms().single().soundMode)
    }

    @Test fun snoozeSurvivesTheFeedDroppingTheEntry() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val now = now()
        val events = romancecarEventsFromBooking(point("wake", now + 15 * hour), now)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))
        val alarm = repo.getAlarms().single()
        db.occurrenceDao().insertScheduled(alarm.id, alarm.groupId, now + 5 * 60_000L, 1)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now))
        assertTrue(db.alarmDao().getById(alarm.id)!!.enabled)
        assertTrue(repo.getAllScheduled().any { it.alarmId == alarm.id && it.snoozeCount == 1 })
    }

    @Test fun waitingAlarmIsWithdrawnWhenItsMailGoesAway() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val now = now()
        val events = romancecarEventsFromBooking(point("wake", now + 15 * hour), now)
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))
        val alarm = repo.getAlarms().single()
        assertTrue(RomancecarAlarmImporter.sync(context, repo, emptyList(), now))
        assertFalse(db.alarmDao().getById(alarm.id)!!.enabled)
        assertTrue(repo.getAllScheduled().none { it.alarmId == alarm.id })
    }

    @Test fun armedAudibleAlarmsAreReportedAndWithdrawnOnesAreNot() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val now = now(); val ringAt = now + 15 * hour
        val events = romancecarEventsFromBooking(point("wake", ringAt), now)
        assertTrue(RomancecarAlarmImporter.pointAcks(context).isEmpty())
        assertTrue(RomancecarAlarmImporter.sync(context, repo, events, now))
        assertEquals(listOf("wake|$ringAt"), RomancecarAlarmImporter.pointAcks(context))
        // not yet inside the 23 h arming window: nothing is armed, so nothing is reported
        assertTrue(RomancecarAlarmImporter.sync(context, repo, romancecarEventsFromBooking(point("wake", now + 30 * hour), now), now))
        assertTrue(RomancecarAlarmImporter.pointAcks(context).isEmpty())
        // silent kinds are never reported
        assertTrue(RomancecarAlarmImporter.sync(context, repo, romancecarEventsFromBooking(point("notice", now + 3 * hour), now), now))
        assertTrue(RomancecarAlarmImporter.pointAcks(context).isEmpty())
    }
}
