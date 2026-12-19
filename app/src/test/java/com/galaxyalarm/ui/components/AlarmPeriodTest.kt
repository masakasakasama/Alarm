package com.galaxyalarm.ui.components

import androidx.compose.ui.graphics.luminance
import com.galaxyalarm.ui.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmPeriodTest {
    @Test
    fun periodChangesAtNoonAndMidnightWithoutChangingTheTwelveHourReadout() {
        val examples = listOf(
            Triple(0, 0, "12:00 AM"),
            Triple(5, 3, "5:03 AM"),
            Triple(11, 59, "11:59 AM"),
            Triple(12, 0, "12:00 PM"),
            Triple(17, 3, "5:03 PM"),
            Triple(17, 9, "5:09 PM"),
            Triple(23, 59, "11:59 PM"),
        )
        for ((hour, minute, expected) in examples) {
            val period = AlarmPeriod.fromHour(hour)
            assertEquals(expected, "${TimeFormat.hourMinuteOnly(hour, minute)} ${period.label}")
        }
    }

    @Test
    fun bothPeriodsHaveDistinctColorsAndAtLeastSevenToOneTextContrast() {
        assertNotEquals(AlarmPeriod.AM.foreground, AlarmPeriod.PM.foreground)
        assertNotEquals(AlarmPeriod.AM.container, AlarmPeriod.PM.container)
        for (period in AlarmPeriod.entries) {
            val contrast = (period.foreground.luminance() + .05f) / (period.container.luminance() + .05f)
            assertTrue("${period.label} contrast was $contrast", contrast >= 7f)
        }
    }
}
