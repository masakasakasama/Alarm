package com.galaxyalarm

import androidx.room.Room
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.SoundMode
import com.galaxyalarm.data.model.VibrationPattern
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

/** Pins down behaviour that had no test, so that restructuring the repository cannot change it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class RepositoryCharacterizationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databases = mutableListOf<AppDatabase>()
    private lateinit var db: AppDatabase
    private lateinit var repo: AlarmRepository

    private fun create(): Pair<AppDatabase, AlarmRepository> {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        databases += database
        val scheduler = AlarmScheduler(context, database.groupDao(), database.alarmDao(),
            database.occurrenceDao(), database.eventLogDao(), PermissionChecker(context))
        return database to AlarmRepository(database, database.groupDao(), database.alarmDao(),
            database.occurrenceDao(), database.eventLogDao(), scheduler)
    }

    @Before fun setup() { create().let { db = it.first; repo = it.second } }
    @After fun tearDown() { databases.forEach { it.close() } }

    private fun AlarmItem.withoutIdentity() = copy(id = 0, groupId = 0, createdAt = 0, updatedAt = 0)

    @Test fun backupRestoresEverySettingAndOnlyOnce() = runBlocking {
        val group = db.groupDao().insert(AlarmGroup(name = "出張", sortOrder = 3))
        val on = repo.saveAlarmChecked(AlarmItem(
            groupId = group, label = "空港", hour = 5, minute = 45, weekdaysMask = 5,
            soundMode = SoundMode.VIBRATE_ONLY, ringtoneUri = "content://tone", vibrationEnabled = true,
            vibrationPattern = VibrationPattern.LONG, snoozeEnabled = false, snoozeMinutes = 9,
            maxSnoozeCount = 1, autoStopMinutes = 7, fadeInSeconds = 30,
        )).alarmId
        val off = db.alarmDao().insert(AlarmItem(groupId = group, hour = 22, minute = 10, enabled = false))
        val json = repo.exportBackupJson()

        val root = JSONObject(json)
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals(1, root.getJSONArray("groups").length())
        assertEquals("出張", root.getJSONArray("alarms").getJSONObject(0).getString("groupName"))

        val (otherDb, other) = create()
        assertEquals(1 to 2, other.mergeBackupJson(json))
        val restoredGroup = other.getVisibleGroups().single()
        assertEquals("出張" to 3, restoredGroup.name to restoredGroup.sortOrder)
        val restored = other.getAlarms().associateBy { it.hour }
        assertEquals(repo.getAlarm(on)!!.withoutIdentity(), restored.getValue(5).withoutIdentity())
        assertEquals(repo.getAlarm(off)!!.withoutIdentity(), restored.getValue(22).withoutIdentity())
        assertEquals(listOf(restored.getValue(5).id), otherDb.occurrenceDao().getAllScheduled().map { it.alarmId })

        assertEquals(0 to 0, other.mergeBackupJson(json))
    }

    @Test fun anInvalidBackupChangesNothing() = runBlocking {
        val json = """{"groups":[{"localId":1,"name":"壊れ"}],
            "alarms":[{"groupLocalId":1,"hour":7,"minute":0},{"groupLocalId":1,"hour":8,"minute":0,"soundMode":"LOUD"}]}"""
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.mergeBackupJson(json) } }
        assertTrue(repo.getAlarms().isEmpty())
        assertTrue(repo.getVisibleGroups().isEmpty())
    }

    @Test fun imagePresetsAreAddedOnceAndOff() = runBlocking {
        val first = repo.ensureImagePresetGroups()
        assertEquals(6 to 26, first)
        assertEquals(listOf("電車内", "ロマ 8:31発", "ホテル", "在宅", "午前在宅", "飛行機"),
            repo.getVisibleGroups().map { it.name })
        assertTrue(repo.getAlarms().none { it.enabled })
        val silent = repo.getAlarms().single { it.label == "音なし" }
        assertEquals(SoundMode.VIBRATE_ONLY, silent.soundMode)
        assertEquals(0 to 0, repo.ensureImagePresetGroups())
    }

    @Test fun savingAnAlarmAsOffCancelsItsReservation() = runBlocking {
        val group = db.groupDao().insert(AlarmGroup(name = "手動"))
        val id = repo.saveAlarmChecked(AlarmItem(groupId = group, hour = 6, minute = 0)).alarmId
        val result = repo.saveAlarmChecked(repo.getAlarm(id)!!.copy(label = "休み", enabled = false))
        assertTrue(result.scheduled)
        assertEquals("休み", repo.getAlarm(id)!!.label)
        assertFalse(repo.getAlarm(id)!!.enabled)
        assertTrue(repo.getAllScheduled().isEmpty())
    }

    @Test fun savingAsOffReportsDuplicatesAndMissingRows() = runBlocking {
        val group = db.groupDao().insert(AlarmGroup(name = "手動"))
        val first = repo.saveAlarmChecked(AlarmItem(groupId = group, hour = 6, minute = 0)).alarmId
        val copy = repo.saveAlarmChecked(AlarmItem(groupId = group, hour = 6, minute = 0, enabled = false))
        assertEquals(first, copy.duplicateOf)
        assertFalse(copy.scheduled)
        val gone = repo.saveAlarmChecked(AlarmItem(id = 999, groupId = group, hour = 9, minute = 0, enabled = false))
        assertEquals("アラームが見つかりません。", gone.error)
        val noGroup = repo.saveAlarmChecked(AlarmItem(groupId = 999, hour = 9, minute = 0))
        assertEquals("選択したグループが見つかりません。", noGroup.error)
        assertEquals(1, repo.getAlarms().size)
    }
}
