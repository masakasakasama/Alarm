package com.galaxyalarm.appfunctions

import android.app.PendingIntent
import androidx.appfunctions.AppFunctionContext
import androidx.room.Room
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.repo.AlarmRepository
import com.galaxyalarm.reliability.PermissionChecker
import com.galaxyalarm.scheduler.AlarmScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class AlarmAppFunctionsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: AlarmRepository
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun createInMemoryRepo() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val scheduler = AlarmScheduler(context, db.groupDao(), db.alarmDao(), db.occurrenceDao(),
            db.eventLogDao(), PermissionChecker(context))
        repo = AlarmRepository(db, db.groupDao(), db.alarmDao(), db.occurrenceDao(), db.eventLogDao(), scheduler)
    }

    @After fun closeDb() { db.close() }

    @Test fun invalidIdsAndTimesDoNotOpenOrModifyTheApp() = runBlocking {
        val noAccess = object : AppFunctionContext {
            override val context: android.content.Context get() = error("Should fail validation before touching app state")
        }
        val f = AlarmAppFunctions()
        assertEquals("invalid_input", f.addAlarm(noAccess, 24, 0, "").status)
        assertEquals("invalid_input", f.addAlarm(noAccess, 8, -1, "").status)
        assertEquals("invalid_input", f.addAlarm(noAccess, 8, 0, "a\nb").status)
        assertEquals("invalid_input", f.addAlarm(noAccess, 8, 0, "X".repeat(81)).status)
        assertEquals("invalid_input", f.listAlarms(noAccess, -1L).status)
        assertEquals("invalid_input", f.deleteAlarm(noAccess, 0L).status)
        assertNull(f.deleteAlarm(noAccess, -1L).confirmation)
        assertTrue(repo.getAlarms().isEmpty())
    }

    @Test fun confirmationExpiresAndAnEditedAlarmIsNotDeleted() = runBlocking {
        val groupId = repo.ensureDefaultGroup()
        val saved = repo.saveAlarmChecked(AlarmItem(groupId = groupId, hour = 7, minute = 2))
        assertTrue(saved.scheduled)
        val original = repo.getAlarm(saved.alarmId)!!
        val pending = ConfirmAppFunctionDeleteActivity.confirmation(context, original)
        assertEquals(ConfirmAppFunctionDeleteActivity::class.java.name, shadowOf(pending).savedIntent.component?.className)
        assertTrue(shadowOf(pending).flags and PendingIntent.FLAG_ONE_SHOT != 0)
        assertTrue(shadowOf(pending).flags and PendingIntent.FLAG_IMMUTABLE != 0)
        val otherPrompt = ConfirmAppFunctionDeleteActivity.confirmation(context, original)
        assertNotEquals(shadowOf(pending).savedIntent.data, shadowOf(otherPrompt).savedIntent.data)
        assertNotNull("creating a prompt must not delete the alarm", repo.getAlarm(original.id))
        assertTrue(AlarmFunctionInput.isConfirmationFresh(1000, 120_999))
        assertFalse(AlarmFunctionInput.isConfirmationFresh(1000, 121_001))
        assertFalse(AlarmFunctionInput.isConfirmationFresh(2000, 1000))
        db.alarmDao().update(original.copy(label = "edited while confirmation was open"))
        assertFalse(repo.deleteAlarmIfUnchanged(original))
        assertEquals("edited while confirmation was open", repo.getAlarm(original.id)?.label)
        assertTrue(repo.deleteAlarmIfUnchanged(repo.getAlarm(original.id)!!))
        assertNull(repo.getAlarm(original.id))
        assertTrue(repo.getAllScheduled().none { it.alarmId == original.id })
    }

    @Test fun listUsesStableIdsAndBoundedPages() = runBlocking {
        val group = repo.ensureDefaultGroup()
        val ids = List(30) { i -> db.alarmDao().insert(AlarmItem(groupId = group, hour = 8, minute = i, enabled = false)) }
        assertEquals(ids.take(26), repo.getAppFunctionAlarmPage(0, 26).map { it.id })
        assertEquals(ids.drop(25), repo.getAppFunctionAlarmPage(ids[24], 26).map { it.id })
        assertTrue(repo.getAppFunctionAlarmPage(ids.last(), 26).isEmpty())
    }
}
