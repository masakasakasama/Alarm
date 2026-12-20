package com.galaxyalarm.automation

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ChargeModeSignalTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)!!

    @Test fun protectReplacesFullUnderStableSamsungKeywordsAndTheSilentChannel() {
        assertTrue(ChargeModeSignal.post(context, ChargeMode.FULL))
        val full = manager.activeNotifications.single()
        assertEquals("#FULL100", full.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        val channel = manager.getNotificationChannel(full.notification.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertFalse(channel.shouldVibrate())

        assertTrue(ChargeModeSignal.post(context, ChargeMode.PROTECT))
        val protect = manager.activeNotifications.single()
        assertEquals(full.id, protect.id)
        assertEquals("#PROTECT", protect.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test fun notificationDenialIsNotReportedAsPosted() {
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(ChargeModeSignal.post(context, ChargeMode.PROTECT))
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
