package com.galaxyalarm

import android.appwidget.AppWidgetManager
import android.widget.TextView
import androidx.room.Room
import com.galaxyalarm.data.db.AppDatabase
import com.galaxyalarm.data.entity.AlarmGroup
import com.galaxyalarm.data.entity.AlarmItem
import com.galaxyalarm.data.model.OccurrenceStatus
import com.galaxyalarm.widget.NextAlarmLockTinyWidgetProvider
import com.galaxyalarm.widget.NextAlarmLockWideWidgetProvider
import com.galaxyalarm.widget.NextAlarmWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar

/** 変更側が更新を一切呼ばなくても、ロック画面ウィジェットがDBに追従することを確認する。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class NextAlarmWidgetSyncTest {
    private val app = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reservationChanges = MutableStateFlow(0L)
    @Volatile private var reserved = true
    private lateinit var db: AppDatabase
    private var tiny = 0
    private var wide = 0

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        tiny = widgets.createWidget(NextAlarmLockTinyWidgetProvider::class.java, R.layout.widget_next_alarm_lock_tiny)
        wide = widgets.createWidget(NextAlarmLockWideWidgetProvider::class.java, R.layout.widget_next_alarm_lock_wide)
        scope.launch { NextAlarmWidgetProvider.keepInSync(app, db, reservationChanges) { reserved } }
    }

    @After fun tearDown() {
        scope.cancel()
        db.close()
    }

    @Test fun lockScreenWidgetsFollowEveryDatabaseChange() = runBlocking {
        awaitTimes("なし", "予定なし")

        val groupId = db.groupDao().insert(AlarmGroup(name = "ロマ 8:11発"))
        val late = db.alarmDao().insert(AlarmItem(groupId = groupId, hour = 7, minute = 30, enabled = true))
        val early = db.alarmDao().insert(AlarmItem(groupId = groupId, hour = 6, minute = 15, enabled = true))
        db.occurrenceDao().insertScheduled(late, groupId, tomorrowAt(7, 30), 0)
        awaitTimes("7:30 AM", "7:30 AM")

        // より早いアラームを追加
        val first = db.occurrenceDao().insertScheduled(early, groupId, tomorrowAt(6, 15), 0)
        awaitTimes("6:15 AM", "6:15 AM")

        // 鳴動済み・取り消し
        db.occurrenceDao().setStatus(first.id, OccurrenceStatus.FIRED, System.currentTimeMillis())
        awaitTimes("7:30 AM", "7:30 AM")

        // グループOFF → ON
        db.groupDao().setEnabled(groupId, false, System.currentTimeMillis())
        awaitTimes("なし", "予定なし")
        db.groupDao().setEnabled(groupId, true, System.currentTimeMillis())
        awaitTimes("7:30 AM", "7:30 AM")

        // DBは同じままOS側の予約だけが変わった場合
        reserved = false
        reservationChanges.value += 1
        awaitTimes("なし", "予定なし")
        reserved = true
        reservationChanges.value += 1
        awaitTimes("7:30 AM", "7:30 AM")

        // アラームOFF
        db.alarmDao().setEnabled(late, false, System.currentTimeMillis())
        awaitTimes("なし", "予定なし")
    }

    private suspend fun awaitTimes(expectedTiny: String, expectedWide: String) {
        withTimeoutOrNull(10_000L) {
            while (timeOf(tiny) != expectedTiny || timeOf(wide) != expectedWide) delay(20L)
        }
        assertEquals(expectedTiny, timeOf(tiny))
        assertEquals(expectedWide, timeOf(wide))
    }

    private fun timeOf(widgetId: Int): String =
        shadowOf(AppWidgetManager.getInstance(app)).getViewFor(widgetId)
            .findViewById<TextView>(R.id.widget_lock_time).text.toString()

    private fun tomorrowAt(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
