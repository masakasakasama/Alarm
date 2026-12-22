package com.galaxyalarm.ring

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.Vibrator
import com.galaxyalarm.scheduler.AlarmIntents
import com.galaxyalarm.service.AlarmService
import com.galaxyalarm.timer.TimerController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** タイマーに通常アラームが重なり、アラームだけ止まった後もタイマーが鳴り続けること。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OverlappingRingTest {
    @After fun tearDown() { ActiveAlarms.clear() }

    private fun stopOne(service: AlarmService, occurrenceId: Long) {
        AlarmService::class.java.getDeclaredMethod("stopOne", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(service, occurrenceId)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun timerOutputReturnsWhenOverlappingAlarmStops() {
        val controller = Robolectric.buildService(AlarmService::class.java).create()
        val service = controller.get()
        val vibrator = service.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        shadowOf(vibrator).setHasVibrator(true)
        val timerId = 7
        val timerOccurrence = TimerController.occurrenceId(timerId)
        try {
            service.onStartCommand(
                Intent(service, AlarmService::class.java).apply {
                    action = AlarmIntents.ACTION_TIMER_FIRE
                    putExtra(AlarmIntents.EXTRA_TIMER_ID, timerId)
                    putExtra(AlarmIntents.EXTRA_TIMER_SOUND, false)
                },
                0, 1,
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(timerOccurrence, ActiveAlarms.top()?.occurrenceId)
            assertTrue("timer must vibrate first", shadowOf(vibrator).isVibrating)

            // 重なったアラームが共有の再生出力を引き取った状態を作る。
            val alarmOccurrence = 9_001L
            ActiveAlarms.push(ActiveAlarm(alarmOccurrence, 12L, "起床", "7:00 AM"))
            vibrator.cancel()

            stopOne(service, alarmOccurrence)
            assertEquals(timerOccurrence, ActiveAlarms.top()?.occurrenceId)
            assertTrue("timer output must return", shadowOf(vibrator).isVibrating)

            // 最後の1件を止めたら、復帰せず終わる。
            stopOne(service, timerOccurrence)
            assertTrue(ActiveAlarms.isEmpty())
            assertFalse(shadowOf(vibrator).isVibrating)
        } finally {
            controller.destroy()
        }
    }
}
